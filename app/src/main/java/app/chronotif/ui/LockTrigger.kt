// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import app.chronotif.LockPolicy
import app.chronotif.Prefs
import app.chronotif.R
import kotlin.math.abs

/** Visible bounded swipe target; never a transparent touch layer over keyguard. */
@SuppressLint("RtlHardcoded")
internal class LockTrigger(private val service: AccessibilityService) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private var view: TextView? = null
    private fun dp(n: Int) = (service.resources.displayMetrics.density * n + .5f).toInt()
    private fun allowed() = service.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT &&
        service.getSystemService(PowerManager::class.java).isInteractive &&
        Settings.canDrawOverlays(service) && LockPolicy.allowsOnDemand(service)

    fun refresh(noOwnUi: Boolean) {
        if (!noOwnUi || !allowed()) { hide(); return }
        val bounds = wm.currentWindowMetrics.bounds
        val w = bounds.width()
        val h = bounds.height()
        val safe = LockTriggerGeometry.calculate(w, h, dp(12),
            app.chronotif.FingerprintSensor.top(service), Prefs.lockTriggerX, Prefs.lockTriggerY,
            Prefs.lockTriggerWidth, Prefs.lockTriggerHeight)
        if (safe == null) { hide(); return }
        val (x, y, width, height) = safe
        val p = WindowManager.LayoutParams(width, height, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            this.x = x
            this.y = y
            title = "Chronotif notification trigger"
            setFitInsetsTypes(0)
        }
        try {
            val old = view
            if (old != null) wm.updateViewLayout(old, p)
            else {
                val v = makeButton()
                wm.addView(v, p)
                view = v
            }
        } catch (e: RuntimeException) {
            Log.w("LockTrigger", "Could not attach trigger", e)
            hide()
        }
    }
    fun hide() {
        view?.let { runCatching { wm.removeViewImmediate(it) } }
        view = null
    }
    private fun makeButton(): TextView = object : TextView(service) {
        private var downX = 0f
        private var downY = 0f
        init {
            text = "⌃"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(0x19333740)
                setStroke(dp(1), 0x44888888)
                cornerRadius = dp(16).toFloat()
            }
            contentDescription = service.getString(R.string.lock_trigger_label)
            isClickable = true
        }
        override fun performClick(): Boolean {
            super.performClick()
            if (Prefs.lockTriggerTap) open()
            return true
        }
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = event.rawX; downY = event.rawY; return true }
                MotionEvent.ACTION_UP -> {
                    val dy = downY - event.rawY
                    val dx = abs(event.rawX - downX)
                    if (dy > dp(48) && dy > dx) open()
                    else if (abs(dy) < dp(12) && dx < dp(12)) performClick()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> return true
                else -> return true
            }
        }
    }
    private fun open() {
        if (!allowed()) { hide(); return }
        try {
            service.startActivity(LockActivity.onDemand(service))
            hide()
        } catch (e: RuntimeException) {
            Log.w("LockTrigger", "Could not open notifications", e)
        }
    }
}
