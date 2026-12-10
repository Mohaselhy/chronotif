// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.LinearGradient
import android.graphics.Shader
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.qmdeve.liquidglass.widget.LiquidGlassView

/** An isolated experiment with QmDeve's view renderer.
 * Only the synthetic source in this container is sampled. Never bind a system
 * window, notification view, lock screen, wallpaper or screen capture.
 */
internal class RefractionLabPreview(context: Context) : FrameLayout(context) {
    private fun px(dp: Int): Int = (dp * resources.displayMetrics.density + .5f).toInt()

    init {
        minimumHeight = px(176)
        val source = FrameLayout(context)
        source.addView(DemoBackdrop(context), LayoutParams(-1, -1))
        addView(source, LayoutParams(-1, px(176)))

        val glassFrame = LayoutParams(-1, px(74), Gravity.CENTER).apply {
            leftMargin = px(12)
            rightMargin = px(12)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            val lens = LiquidGlassView(context)
            lens.setDraggableEnabled(false)
            lens.setElasticEnabled(false)
            lens.setTouchEffectEnabled(false)
            lens.setCornerRadius(px(30).toFloat())
            lens.setRefractionHeight(px(18).toFloat())
            lens.setRefractionOffset(px(45).toFloat())
            lens.setBlurRadius(6f)
            lens.setDispersion(.35f)
            lens.setTintAlpha(.12f)
            addView(lens, glassFrame)
            lens.bind(source)
        }
        // Keep readable sample text outside the lens sampling source.
        val label = TextView(context).apply {
            text = context.getString(app.chronotif.R.string.refraction_lab_sample)
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setShadowLayer(3f, 0f, 1f, Color.BLACK)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addView(label, LayoutParams(-1, px(74), Gravity.CENTER).apply {
            leftMargin = px(22)
            rightMargin = px(22)
        })
    }

    private class DemoBackdrop(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w > 0 && h > 0) {
                paint.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(),
                    intArrayOf(0xff202a58.toInt(), 0xff008c96.toInt(), 0xff945cc0.toInt()),
                    null, Shader.TileMode.CLAMP)
            }
        }
        override fun onDraw(canvas: Canvas) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            // Deliberately high-contrast geometry makes refraction visible.
            val stripe = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99ffffff.toInt(); strokeWidth = 3f }
            for (i in 0..6) {
                val x = width * i / 6f
                canvas.drawLine(x - height * .3f, 0f, x + height * .3f, height.toFloat(), stripe)
            }
        }
    }
}
