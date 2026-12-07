// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import app.chronotif.Prefs
import app.chronotif.R
import app.chronotif.core.LockClock

/**
 * A small lock-screen view for *Settings → Lock screen*: the date and the clock over a stand-in
 * wallpaper, resting with nothing New (an "N earlier" line) above Tap to unlock, so the clock can
 * go as low as the slider takes it. It's placed by the same rule as the real view (ADR 0036)
 * and redrawn as Clock position and Clock size move. It's laid out at the screen's real size and
 * drawn scaled down, so text and gaps keep the proportions they have when the phone is locked.
 * The real wallpaper isn't drawn: reading it needs a storage permission.
 */
@SuppressLint("ViewConstructor")
class LockClockPreview(context: Context) : FrameLayout(context) {
    private val app = context.applicationContext
    private val pal = Palette(app, overBlur = false)
    private val screenW: Int
    private val screenH: Int

    private val date = TextClock(context).apply {
        format12Hour = "EEEE, d MMMM"
        format24Hour = "EEEE, d MMMM"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        setTextColor(pal.onScrim)
    }
    private val clock = TextClock(context).apply {
        format12Hour = "h:mm"
        format24Hour = "H:mm"
        setTextColor(pal.onScrim)
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 500, false)
        includeFontPadding = false
    }
    private val clockBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        addView(date, Ui.lp(-2).apply { topMargin = dp(28) })
        addView(clock, Ui.lp(-2))
    }
    /** The "N earlier" line the view rests with when nothing is New. */
    private val pile = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        addView(Ui.text(context, 13f, pal.onScrim, bold = true, lines = 1).apply {
            text = context.getString(R.string.earlier_count, 3)
            background = pal.pressablePill(dp(15).toFloat())
            setPadding(dp(12), dp(7), dp(12), dp(7))
        }, Ui.lp(-2))
    }
    /** Where the clock and the Pile rest: the room between the status bar and Tap to unlock. */
    private val stage = object : FrameLayout(context) {
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            place()
        }
    }
    private val screen = LinearLayout(context)

    init {
        val bounds = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
        screenW = bounds.width()
        screenH = bounds.height()
        Ui.clipRounded(this, dp(20).toFloat())
        screen.apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF3A4A7A.toInt(), 0xFF7A4E8C.toInt(), 0xFFD08A6A.toInt()))
            // The status bar above and the navigation handle below, as most phones have them.
            setPadding(0, dp(36), 0, dp(16))
            stage.addView(pile, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                leftMargin = dp(12); rightMargin = dp(12); bottomMargin = dp(8)
            })
            stage.addView(clockBox, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
            addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, dp(6), 0, dp(14))
                minimumHeight = dp(LockShortcuts.SIZE_DP) + dp(20)
                addView(ImageView(context).apply {
                    setImageResource(R.drawable.ic_fingerprint)
                    imageTintList = ColorStateList.valueOf(pal.onScrimSecondary)
                }, LinearLayout.LayoutParams(dp(26), dp(26)).apply { bottomMargin = dp(4) })
                addView(Ui.text(context, 13f, pal.onScrimSecondary).apply { setText(R.string.tap_to_unlock) }, Ui.lp(-2))
            }, Ui.lp())
        }
        addView(screen)
        screen.pivotX = 0f
        screen.pivotY = 0f
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        refresh()
    }

    /** Draws the current Clock position and Clock size. Cheap enough to run on every slider step. */
    fun refresh() {
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, Prefs.lockClockSize.toFloat())
        // A new size lays the stage out again, which places the clock; a new position only moves it.
        if (!stage.isLayoutRequested) place()
    }

    /** Rests the clock where Clock position puts it, clear of the earlier line, as the real view does. */
    private fun place() {
        val h = clockBox.height
        if (h == 0) return
        val clear = dp(LockClock.CLEARANCE_DP)
        val wanted = LockClock.wanted(Prefs.lockClockPosition, stage.height, h, clear)
        clockBox.translationY = LockClock.rest(wanted, h, pile.top, clear).toFloat()
    }

    private val scale: Float get() = if (screenW == 0) 1f else width.toFloat() / screenW

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = minOf(MeasureSpec.getSize(widthMeasureSpec), dp(WIDTH_DP))
        screen.measure(MeasureSpec.makeMeasureSpec(screenW, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(screenH, MeasureSpec.EXACTLY))
        setMeasuredDimension(w, (screenH.toLong() * w / maxOf(1, screenW)).toInt())
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        screen.layout(0, 0, screenW, screenH)
        screen.scaleX = scale
        screen.scaleY = scale
    }

    private companion object {
        /** About a third of a phone's width: big enough to read, small enough to keep the sliders in view. */
        const val WIDTH_DP = 150
    }
}
