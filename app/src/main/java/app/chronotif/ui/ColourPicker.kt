// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import app.chronotif.R
import app.chronotif.core.Appearance
import kotlin.math.roundToInt

/**
 * The Accent colour picker (ADR 0033): Hue, Vividness and Shade, each a bar showing the colours
 * it moves through, over a sample of a count and a Send button in the colour being made.
 */
@SuppressLint("ViewConstructor")
class ColourPicker(
    context: Context,
    start: Appearance.Custom,
) : LinearLayout(context) {
    var colour: Appearance.Custom = start
        private set

    private val swatch = View(context)
    private val badge = Ui.text(context, 13f, 0, bold = true, lines = 1).apply {
        text = "2"
        gravity = Gravity.CENTER
        minWidth = dp(24)
        setPadding(dp(7), dp(3), dp(7), dp(3))
    }
    private val send = Ui.text(context, 14f, 0, bold = true, lines = 1).apply {
        setText(R.string.send)
        gravity = Gravity.CENTER
        setPadding(dp(18), dp(9), dp(18), dp(9))
    }
    private val hue = Bar(context, R.string.colour_hue, 359) { colour = colour.copy(hue = it); update() }
    private val vividness = Bar(context, R.string.colour_vividness, 100) { colour = colour.copy(vividness = it); update() }
    private val shade = Bar(context, R.string.colour_shade, 100) { colour = colour.copy(shade = it); update() }

    /** The dialog theme's own secondary text colour, light or dark. */
    private val labelColour = context.obtainStyledAttributes(intArrayOf(android.R.attr.textColorSecondary)).let {
        val colour = it.getColor(0, 0xFF808080.toInt())
        it.recycle()
        colour
    }

    init {
        orientation = VERTICAL
        setPadding(dp(24), dp(8), dp(24), dp(4))
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(swatch, LayoutParams(dp(48), dp(48)))
            addView(badge, LayoutParams(-2, -2).apply { marginStart = dp(16) })
            addView(send, LayoutParams(-2, -2).apply { marginStart = dp(12) })
        }, LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        for (bar in listOf(hue, vividness, shade)) {
            addView(Ui.text(context, 13f, labelColour, bold = true, lines = 1).apply { setText(bar.label) },
                LayoutParams(-2, -2).apply { topMargin = dp(10) })
            addView(bar, LayoutParams(-1, dp(40)))
        }
        hue.value = colour.hue
        vividness.value = colour.vividness
        shade.value = colour.shade
        update()
    }

    private fun update() {
        val rgb = colour.rgb or 0xFF000000.toInt()
        val on = Appearance.onAccent(rgb)
        swatch.background = Ui.rounded(rgb, dp(24).toFloat())
        badge.background = Ui.rounded(rgb, dp(12).toFloat())
        badge.setTextColor(on)
        send.background = Ui.rounded(rgb, dp(20).toFloat())
        send.setTextColor(on)
        // Each bar shows the colours its own slider moves through, the others held where they are.
        hue.colours = IntArray(13) { colour.copy(hue = minOf(it * 30, 359)).rgb }
        vividness.colours = IntArray(6) { colour.copy(vividness = it * 20).rgb }
        shade.colours = IntArray(6) { colour.copy(shade = it * 20).rgb }
        for (b in listOf(hue, vividness, shade)) b.thumbColour = rgb
    }

    /** A gradient track with a ring for a thumb; dragging anywhere along it sets the value. */
    private class Bar(context: Context, val label: Int, private val max: Int, private val onChange: (Int) -> Unit) : View(context) {
        var value = 0
            set(v) {
                field = v.coerceIn(0, max)
                stateDescription = "${(field * 100f / max).roundToInt()}%"
                invalidate()
            }
        var colours: IntArray = intArrayOf(0, 0)
            set(v) {
                field = v.map { it or 0xFF000000.toInt() }.toIntArray()
                shaderFor = -1
                invalidate()
            }
        var thumbColour = 0
            set(v) {
                field = v
                invalidate()
            }
        private val track = Paint(Paint.ANTI_ALIAS_FLAG)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        private val radius = context.dp(14).toFloat()
        /** The width the track's shader was made for; -1 after the colours change. */
        private var shaderFor = -1

        init {
            contentDescription = context.getString(label)
            isFocusable = true
        }

        override fun onDraw(canvas: Canvas) {
            val inset = radius
            val cy = height / 2f
            val h = context.dp(14) / 2f
            if (shaderFor != width) {
                track.shader = LinearGradient(inset, 0f, width - inset, 0f, colours, null, Shader.TileMode.CLAMP)
                shaderFor = width
            }
            rect.set(inset - h, cy - h, width - inset + h, cy + h)
            canvas.drawRoundRect(rect, h, h, track)
            val x = inset + (width - 2 * inset) * value / max
            paint.style = Paint.Style.FILL
            paint.color = thumbColour or 0xFF000000.toInt()
            canvas.drawCircle(x, cy, radius - context.dp(3), paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = context.dp(3).toFloat()
            paint.color = 0xFFFFFFFF.toInt()
            canvas.drawCircle(x, cy, radius - context.dp(3), paint)
            paint.strokeWidth = context.dp(1).toFloat()
            paint.color = 0x66000000
            canvas.drawCircle(x, cy, radius - context.dp(1), paint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                    // A dialog's scrolling parent would otherwise take a slightly slanted drag.
                    parent?.requestDisallowInterceptTouchEvent(true)
                    set(((e.x - radius) / (width - 2 * radius) * max).roundToInt())
                }
                MotionEvent.ACTION_UP -> performClick()
            }
            return true
        }

        override fun performClick(): Boolean = super.performClick()

        private fun set(v: Int) {
            val n = v.coerceIn(0, max)
            if (n == value) return
            value = n
            onChange(n)
        }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.className = android.widget.SeekBar::class.java.name
            info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(
                AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0f, max.toFloat(), value.toFloat(),
            )
            if (value > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
            if (value < max) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        }

        override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
            val step = (max / 20).coerceAtLeast(1)
            return when (action) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { set(value + step); true }
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { set(value - step); true }
                else -> super.performAccessibilityAction(action, arguments)
            }
        }
    }
}
