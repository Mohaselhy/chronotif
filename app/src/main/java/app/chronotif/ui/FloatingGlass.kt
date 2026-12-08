// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import app.chronotif.Prefs

/** Lightweight glass-inspired material. No wallpaper capture, live blur, or overlay changes. */
internal object FloatingGlass {
    private fun customRgb(): Int? = FloatingCardAppearance.rgb(Prefs.floatingGlassColour)

    fun text(default: Int): Int {
        val selected = FloatingCardAppearance.rgb(Prefs.floatingTextColour)
        val glassRgb = if (Prefs.floatingCardShape == 3) customRgb() else null
        val base = if (selected != null) selected or 0xFF000000.toInt()
            else if (glassRgb != null) {
                if (FloatingCardAppearance.lightText(glassRgb)) 0xFF17191C.toInt() else 0xFFFFFFFF.toInt()
            } else default
        return FloatingCardAppearance.withOpacity(base, Prefs.floatingTextOpacity)
    }

    private fun darkSurface(fg: Int) = FloatingCardAppearance.lightText(fg)

    fun surfaceAlpha(): Int {
        val opacity = Prefs.floatingGlassOpacity
        return if (opacity < 0) FloatingCardAppearance.glassAlpha(Prefs.floatingGlassIntensity)
            else FloatingCardAppearance.opacityAlpha(opacity)
    }

    fun background(radius: Float, fg: Int, ripple: Int): RippleDrawable {
        val dark = darkSurface(fg)
        val cool = Prefs.floatingGlassTint == 1
        val custom = customRgb()
        val opacity = Prefs.floatingGlassOpacity
        val alpha = surfaceAlpha()
        fun argb(rgb: Int, a: Int) = (a.coerceIn(0, 255) shl 24) or rgb
        val top = if (custom != null) FloatingCardAppearance.mixRgb(custom, 0xFFFFFF, 9) else if (dark) (if (cool) 0x41566A else 0x484B50) else (if (cool) 0xECF5FF else 0xFFFFFF)
        val middle = custom ?: if (dark) (if (cool) 0x203244 else 0x25282C) else (if (cool) 0xD9E7F1 else 0xE5E6E8)
        val bottom = if (custom != null) FloatingCardAppearance.mixRgb(custom, 0, 9) else if (dark) (if (cool) 0x142535 else 0x17191C) else (if (cool) 0xC5D6E6 else 0xCDD0D4)
        val base = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(argb(top, alpha), argb(middle, alpha), argb(bottom, if (opacity < 0 && custom == null) alpha + 8 else alpha))).apply {
            cornerRadius = radius
        }
        return RippleDrawable(ColorStateList.valueOf(ripple), base, Ui.rounded(-1, radius))
    }

    /** The collapsed pile hint follows the selected glass material, without adding opacity. */
    fun pilePeekColour(fg: Int, fallback: Int, layer: Int = 0): Int {
        val strength = if (layer == 0) 100 else 80
        if (Prefs.floatingCardShape != 3) return FloatingCardAppearance.withOpacity(fallback, strength)
        val rgb = customRgb()?.let { FloatingCardAppearance.mixRgb(it, 0, 9) }
            ?: if (darkSurface(fg)) {
                if (Prefs.floatingGlassTint == 1) 0x142535 else 0x17191C
            } else {
                if (Prefs.floatingGlassTint == 1) 0xC5D6E6 else 0xCDD0D4
            }
        return FloatingCardAppearance.withOpacity((surfaceAlpha() shl 24) or rgb, strength)
    }

    fun chip(fg: Int): Int = if (darkSurface(fg)) 0x30FFFFFF else 0x22000000
}
