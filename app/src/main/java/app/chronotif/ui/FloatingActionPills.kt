// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import app.chronotif.Content
import app.chronotif.Entry

/** One fixed-height row, shared by the recorder and the one selected media session.
 * Independent hit regions keep the empty space and ordinary notification gestures unchanged. */
@SuppressLint("ViewConstructor")
internal class FloatingActionPills(context: Context, cb: CardCallbacks,
    private val media: View? = null) : FrameLayout(context) {
    private val recorder = RecorderPillView(context, cb)
    private val idleMedia = android.widget.LinearLayout(context).apply {
        orientation = android.widget.LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(0xC52D2D30.toInt())
            setStroke(dp(1), 0x44FFFFFF)
        }
        addView(MediaAppShortcuts.button(context, "YouTube", true) {
            MediaAppShortcuts.openYouTube(context)
        }, android.widget.LinearLayout.LayoutParams(0, -1, 1f))
        addView(MediaAppShortcuts.button(context, "Last music or video app", false) {
            MediaAppShortcuts.openLastPlayer(context)
        }, android.widget.LinearLayout.LayoutParams(0, -1, 1f))
    }
    private val clear = Ui.text(context, 20f, Color.WHITE, lines = 1).apply {
        text = "×"
        gravity = Gravity.CENTER
        contentDescription = "Dismiss all notifications"
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(0xC52D2D30.toInt())
            setStroke(dp(1), 0x44FFFFFF)
        }
    }
    private var recorderShown = false
    private var clearAction: (() -> Unit)? = null
    private var expandedMedia = false

    init {
        clipChildren = true
        addView(media ?: idleMedia, LayoutParams(dp(128), -1, Gravity.RIGHT))
        addView(recorder, LayoutParams(dp(128), -1, Gravity.LEFT))
        addView(clear, LayoutParams(dp(36), dp(36), Gravity.CENTER))
        updateVisibility()
    }

    fun bind(showRecorder: Boolean, recording: Entry?, dismissAll: (() -> Unit)?) {
        recorderShown = showRecorder
        if (showRecorder) {
            if (recording == null) recorder.bindIdle()
            else recorder.bind(recording, Content.of(context, recording, false))
        }
        clearAction = dismissAll
        clear.setOnClickListener { clearAction?.invoke() }
        updateVisibility()
    }

    fun setExpandedMedia(expanded: Boolean) {
        expandedMedia = expanded
        media?.layoutParams = LayoutParams(if (expanded) -1 else dp(128), -1, Gravity.RIGHT)
        updateVisibility()
    }

    private fun updateVisibility() {
        recorder.visibility = if (recorderShown && !expandedMedia) VISIBLE else GONE
        clear.visibility = if (clearAction != null && !expandedMedia) VISIBLE else GONE
        idleMedia.visibility = if (media == null && app.chronotif.Prefs.floatingLockMedia &&
            MediaAppShortcuts.available(context)) VISIBLE else GONE
    }

    fun hitsPill(x: Float, y: Float): Boolean {
        if (recorder.hitsPill(x, y)) return true
        for (child in listOfNotNull(media, clear, idleMedia)) {
            if (!child.isShown || child.width <= 0) continue
            val at = IntArray(2)
            child.getLocationOnScreen(at)
            if (x >= at[0] && x < at[0] + child.width && y >= at[1] && y < at[1] + child.height) return true
        }
        return false
    }
}
