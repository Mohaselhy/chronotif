// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import app.chronotif.CardSource
import app.chronotif.FingerprintSensor
import app.chronotif.LockPolicy
import app.chronotif.R
import kotlin.math.abs

/** A bounded, non-focusable card window, never a replacement keyguard. */
internal class FloatingLockCards(private val service: AccessibilityService) : NotifList.Host {
    override val context: Context = ContextThemeWrapper(service, R.style.Theme_Chronotif_Lock)
    private val wm = service.getSystemService(WindowManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var trigger: View? = null
    private var panel: CardScroll? = null
    private var list: NotifList? = null
    private var ownUiClear = true
    private var observing = false
    private val source = CardSource.Real
    private val changed: () -> Unit = {
        if (allowed()) list?.render() else hideAll()
    }
    private val privacyObserver = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) { hideAll(); refresh(ownUiClear) }
    }
    private val watchdog = object : Runnable {
        override fun run() {
            if (!allowed()) hideAll()
            else if (panel != null || trigger != null) main.postDelayed(this, 250L)
        }
    }
    private fun allowed() = ownUiClear &&
        service.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT &&
        service.getSystemService(PowerManager::class.java).isInteractive &&
        Settings.canDrawOverlays(service) && LockPolicy.allowsFloatingCards(service)

    // Leave the top/status bar and entire lower fingerprint/shortcut region to SystemUI.
    private fun geometry(): FloatingCardGeometry.Bounds? {
        val b = wm.currentWindowMetrics.bounds
        return FloatingCardGeometry.calculate(b.width(), b.height(), service.dp(12), FingerprintSensor.top(service))
    }
    fun recheckWake(refresh: () -> Unit) {
        main.removeCallbacksAndMessages(WAKE_TOKEN)
        for (delay in listOf(150L, 500L, 1200L)) {
            main.postAtTime({ refresh() }, WAKE_TOKEN, android.os.SystemClock.uptimeMillis() + delay)
        }
    }
    fun refresh(noOwnUi: Boolean) {
        ownUiClear = noOwnUi
        if (!allowed()) { hideAll(); return }
        val g = geometry() ?: run { hideAll(); return }
        if (panel != null || trigger != null) return
        try {
            if (!observing) {
                for (key in listOf("lock_screen_show_notifications", "lock_screen_allow_private_notifications")) {
                    service.contentResolver.registerContentObserver(Settings.Secure.getUriFor(key), false, privacyObserver)
                }
                observing = true
            }
            val v = object : TextView(context) {
                private var x = 0f
                private var y = 0f
                private var tracking = false
                init {
                    text = "⌃"
                    textSize = 23f
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    background = Ui.rounded(0x30333740, dp(18).toFloat())
                    contentDescription = context.getString(R.string.floating_lock_trigger)
                }
                override fun onTouchEvent(e: MotionEvent): Boolean {
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> { x = e.rawX; y = e.rawY; tracking = true }
                        MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> tracking = false
                        MotionEvent.ACTION_UP -> {
                            val dy = y - e.rawY
                            if (tracking && dy > dp(40) && dy > abs(e.rawX - x)) open()
                            tracking = false
                        }
                    }
                    return true
                }
            }
            wm.addView(v, params(g.triggerWidth, g.triggerHeight, g.triggerY, "Chronotif swipe handle"))
            trigger = v
            main.removeCallbacks(watchdog)
            main.postDelayed(watchdog, 250L)
        } catch (_: RuntimeException) { hideAll() }
    }
    private fun params(w: Int, h: Int, y: Int, name: String) =
        WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            this.y = y
            title = name
            setFitInsetsTypes(0)
        }
    private fun open() {
        if (!allowed()) { hideAll(); return }
        val g = geometry() ?: return
        removeTrigger()
        val rows = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(service.dp(10), service.dp(6), service.dp(10), service.dp(6))
            setBackgroundColor(Color.TRANSPARENT)
        }
        val scroll = CardScroll(context, g.bottom - g.top) { closeAnimated() }.apply {
            setBackgroundColor(Color.TRANSPARENT)
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(rows, android.widget.FrameLayout.LayoutParams(-1, -2))
        }
        val cards = NotifList(this, rows, onLock = true, floatingLock = true)
        try {
            cards.render()
            // Measure to anchor short lists near the bottom, with no window below the cards.
            scroll.measure(View.MeasureSpec.makeMeasureSpec(g.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(g.bottom - g.top, View.MeasureSpec.AT_MOST))
            val height = scroll.measuredHeight.coerceIn(1, g.bottom - g.top)
            val p = params(g.width, -2, g.bottom - height, "Chronotif floating notification cards")
            // Bottom anchor keeps list growth above the reserved fingerprint region.
            p.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            p.y = g.screenHeight - g.bottom
            if (ValueAnimator.areAnimatorsEnabled()) {
                rows.translationY = service.dp(36).toFloat()
                rows.alpha = 0f
            }
            wm.addView(scroll, p)
            panel = scroll
            list = cards
            source.addListener(changed)
            main.removeCallbacks(watchdog)
            main.post(watchdog)
            if (ValueAnimator.areAnimatorsEnabled()) rows.animate().translationY(0f).alpha(1f).setDuration(220L).start()
        } catch (_: RuntimeException) { hideAll(); refresh(ownUiClear) }
    }
    private fun closeAnimated() {
        val v = panel ?: return
        if (!ValueAnimator.areAnimatorsEnabled()) { closePanel(); refresh(ownUiClear); return }
        v.getChildAt(0).animate().translationY(service.dp(32).toFloat()).alpha(0f).setDuration(180L)
            .withEndAction { if (panel === v) { closePanel(); refresh(ownUiClear) } }.start()
    }
    private fun removeTrigger() {
        trigger?.let { runCatching { wm.removeViewImmediate(it) } }
        trigger = null
    }
    private fun closePanel() {
        main.removeCallbacks(watchdog)
        if (list != null) source.removeListener(changed)
        list = null
        val old = panel
        panel = null
        old?.let { runCatching { wm.removeViewImmediate(it) } }
    }
    fun hideAll() {
        removeTrigger()
        closePanel()
    }
    fun destroy() {
        main.removeCallbacksAndMessages(null)
        hideAll()
        if (observing) runCatching { service.contentResolver.unregisterContentObserver(privacyObserver) }
        observing = false
    }
    override fun launched() { hideAll() }
    override fun guarded(action: () -> Unit) {
        // No unlock requests or deferred actions from an accessibility window.
        hideAll()
        Toast.makeText(service, R.string.floating_lock_unlock_first, Toast.LENGTH_SHORT).show()
        refresh(ownUiClear)
    }
    private class CardScroll(ctx: Context, private val maxHeight: Int, private val close: () -> Unit) : ScrollView(ctx) {
        private var x = 0f
        private var y = 0f
        private var atTop = false
        private var closing = false
        override fun onMeasure(w: Int, h: Int) {
            super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(
                minOf(maxHeight, View.MeasureSpec.getSize(h).takeIf { it > 0 } ?: maxHeight), View.MeasureSpec.AT_MOST))
        }
        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    x = e.rawX; y = e.rawY; atTop = !canScrollVertically(-1); closing = false
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                    atTop = false
                    if (closing) { closing = false; return true }
                }
                MotionEvent.ACTION_MOVE -> if (!closing && atTop &&
                    e.rawY - y > dp(48) && e.rawY - y > abs(e.rawX - x)) {
                    val cancel = MotionEvent.obtain(e)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    closing = true
                }
                MotionEvent.ACTION_UP -> if (closing) {
                    closing = false
                    close()
                    return true
                }
            }
            return if (closing) true else super.dispatchTouchEvent(e)
        }
    }
    private companion object { val WAKE_TOKEN = Any() }
}
