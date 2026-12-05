// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.accessibilityservice.AccessibilityService
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.PowerManager
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.util.Log
import app.chronotif.Act
import app.chronotif.Content
import app.chronotif.Entry
import app.chronotif.LockPolicy
import app.chronotif.NotifStore
import app.chronotif.Prefs
import app.chronotif.R

/**
 * A bounded accessibility overlay, not a lock-screen activity. Only its actual button
 * and expanded window take touches. The system owns authentication and all outside touches.
 * This surface only displays eligible notifications and clears clearable ones.
 */
internal class CompactLockWindow(private val service: AccessibilityService) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private var root: LinearLayout? = null
    private var expanded = false
    private var scroll: ScrollView? = null
    private var permitted = false
    private var entries: List<Entry> = emptyList()

    private fun dp(n: Int) = (n * service.resources.displayMetrics.density + .5f).toInt()
    private fun rounded(colour: Int, radius: Int) = GradientDrawable().apply {
        setColor(colour)
        cornerRadius = dp(radius).toFloat()
    }
    private fun translucent(colour: Int, percent: Int): Int =
        (colour and 0x00FFFFFF) or ((255 * percent / 100) shl 24)

    fun refresh(allowed: Boolean) {
        permitted = allowed
        if (!allowed || service.resources.configuration.orientation != Configuration.ORIENTATION_PORTRAIT ||
            !service.getSystemService(PowerManager::class.java).isInteractive) {
            hide()
            return
        }
        entries = LockPolicy.compactEntries(service)
        if (entries.isEmpty()) {
            hide()
            return
        }
        draw()
    }

    fun hide() {
        root?.let { runCatching { wm.removeViewImmediate(it) } }
        root = null
        scroll = null
        entries = emptyList()
        expanded = false
    }

    private fun colours(p: M3, choice: Int, circle: Boolean): Pair<Int, Int> = when (choice) {
        1 -> if (p.dark) 0xFF42454A.toInt() to Color.WHITE else 0xFFE1E3E8.toInt() to 0xFF202124.toInt()
        2 -> if (p.dark) 0xFF314A70.toInt() to 0xFFE0EBFF.toInt() else 0xFFD7E6FF.toInt() to 0xFF18335C.toInt()
        else -> if (circle) p.primary to p.onPrimary else p.drawer to p.text
    }

    private fun text(value: CharSequence, size: Float, colour: Int) = TextView(service).apply {
        // Each paragraph determines its direction from its own content, including Arabic on English devices.
        text = value
        textSize = size
        setTextColor(colour)
        textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        textAlignment = View.TEXT_ALIGNMENT_TEXT_START
    }

    private fun draw() {
        val metrics = wm.currentWindowMetrics
        val w = metrics.bounds.width()
        val h = metrics.bounds.height()
        val buttonSize = dp(Prefs.compactCircleSize)
        if (w <= buttonSize || h <= buttonSize) { hide(); return }
        val panelWidth = (w * Prefs.compactWidth / 100).coerceAtLeast(buttonSize)
        val panelHeight = (h * Prefs.compactHeight / 100).coerceAtLeast(dp(80))
        val pal = M3(service)
        val (buttonColour, buttonText) = colours(pal, Prefs.compactCircleColour, true)
        val (windowColour, windowText) = colours(pal, Prefs.compactWindowColour, false)
        val oldScroll = scroll?.scrollY ?: 0
        val box = root ?: LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        box.removeAllViews()
        val button = text(if (expanded) "⌃" else "⌄", 26f, buttonText).apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            background = rounded(buttonColour, 100)
            contentDescription = service.getString(if (expanded) R.string.compact_collapse else R.string.compact_expand)
            setOnClickListener {
                expanded = !expanded
                refresh(permitted)
            }
        }
        box.addView(button, LinearLayout.LayoutParams(buttonSize, buttonSize))
        scroll = null
        if (expanded) {
            val list = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }
            val privacy = LockPolicy.Snapshot(service)
            for (entry in entries) {
                val vis = LockPolicy.visibility(entry, privacy)
                if (vis == LockPolicy.Vis.HIDE) continue
                val content = Content.of(service, entry, vis == LockPolicy.Vis.REDACT)
                val row = LinearLayout(service).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = rounded(pal.item, 16)
                    addView(text(content.appName, 12f, pal.textSecondary))
                    addView(text(content.title, 15f, pal.text).apply {
                        setTypeface(typeface, android.graphics.Typeface.BOLD)
                    })
                    val body = content.bigText ?: content.text ?: content.lines.lastOrNull()
                    if (!body.isNullOrBlank()) addView(text(body, 14f, pal.text).apply { maxLines = 6 })
                    if (entry.clearable) {
                        isClickable = true // Receive the DOWN event; a plain tap does nothing.
                        setOnTouchListener(SwipeDismiss(
                            canDismiss = { Prefs.swipeToClear && NotifStore.get(entry.key)?.clearable == true },
                            onDismiss = { NotifStore.get(entry.key)?.let(Act::dismiss) }
                        ))
                    }
                }
                list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            }
            val panel = ScrollView(service).apply {
                isFillViewport = false
                background = rounded(translucent(windowColour, Prefs.compactOpacity), 24)
                clipToOutline = true
                addView(list)
                if (Prefs.headerClock) {
                    list.addView(android.widget.TextClock(service).apply {
                        setTextColor(windowText)
                        textSize = 18f
                        gravity = Gravity.CENTER
                    }, 0)
                }
            }
            scroll = panel
            box.addView(panel, LinearLayout.LayoutParams(panelWidth, panelHeight).apply { topMargin = dp(8) })
            panel.post { if (scroll === panel) panel.scrollTo(0, oldScroll) }
        }
        // The bottom quarter, including the usual in-display fingerprint position, is left alone.
        val params = WindowManager.LayoutParams(
            if (expanded) panelWidth else buttonSize,
            if (expanded) buttonSize + dp(8) + panelHeight else buttonSize,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            title = "Chronotif compact notifications"
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = minOf(h * 28 / 100, (h * 75 / 100 - height).coerceAtLeast(0))
        }
        try {
            if (root == null) { wm.addView(box, params); root = box }
            else wm.updateViewLayout(box, params)
        } catch (e: RuntimeException) {
            Log.w("CompactLockWindow", "Unable to attach notification window", e)
            hide()
        }
    }
}
