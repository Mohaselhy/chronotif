// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider

/**
 * Small hardware-composited elevation for floating cards. No bitmap, extra window,
 * layout changes or drawing over the reserved lock-screen regions.
 */
internal class FloatingCardDepth(private val view: View, private val enabled: Boolean) {
    private val originalOutline = view.outlineProvider
    private val originalElevation = view.elevation
    private var radius = 0f
    private var shadow = 0f
    private var depth = 0
    private var installed = false
    private var isPressed = false
    private val outline = object : ViewOutlineProvider() {
        override fun getOutline(v: View, out: Outline) {
            if (v.width <= 0 || v.height <= 0) {
                out.setEmpty()
                return
            }
            out.setRoundRect(0, 0, v.width, v.height,
                radius.coerceIn(0f, minOf(v.width, v.height) / 2f))
            out.alpha = shadow
        }
    }

    fun apply(newRadius: Float, surfaceAlpha: Int) {
        if (!enabled) return
        val requested = app.chronotif.Prefs.floatingCardDepth
        val strength = FloatingCardAppearance.shadowAlpha(requested, surfaceAlpha)
        if (requested == 0 || strength == 0f) {
            if (installed) {
                installed = false
                view.outlineProvider = originalOutline
                view.elevation = originalElevation
            }
            depth = 0
            return
        }
        val changed = radius != newRadius || shadow != strength || depth != requested
        radius = newRadius
        shadow = strength
        depth = requested
        if (!installed) {
            installed = true
            view.outlineProvider = outline
        }
        if (changed) view.invalidateOutline()
        updateElevation()
    }

    fun pressed(value: Boolean) {
        if (isPressed == value) return
        isPressed = value
        updateElevation()
    }

    private fun updateElevation() {
        if (!installed) return
        val next = view.resources.displayMetrics.density * FloatingCardAppearance.shadowElevation(depth) *
            (if (isPressed) .55f else 1f)
        if (view.elevation != next) view.elevation = next
    }

    fun reset() {
        pressed(false)
    }
}
