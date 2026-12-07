// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import app.chronotif.Prefs

/** Lightweight glass-inspired material. No wallpaper capture, live blur, or overlay changes. */
internal object FloatingGlass {
    fun text(default: Int): Int = FloatingCardAppearance.rgb(Prefs.floatingTextColour)
        ?.let { it or 0xFF000000.toInt() } ?: default

    private fun darkSurface(fg: Int) = FloatingCardAppearance.lightText(fg)

    fun background(radius: Float, strokeWidth: Int, fg: Int, ripple: Int): RippleDrawable {
        val dark = darkSurface(fg)
        val cool = Prefs.floatingGlassTint == 1
        val alpha = FloatingCardAppearance.glassAlpha(Prefs.floatingGlassIntensity)
        fun argb(rgb: Int, a: Int) = (a.coerceIn(0, 255) shl 24) or rgb
        val top = if (dark) (if (cool) 0x41566A else 0x484B50) else (if (cool) 0xECF5FF else 0xFFFFFF)
        val middle = if (dark) (if (cool) 0x203244 else 0x25282C) else (if (cool) 0xD9E7F1 else 0xE5E6E8)
        val bottom = if (dark) (if (cool) 0x142535 else 0x17191C) else (if (cool) 0xC5D6E6 else 0xCDD0D4)
        val base = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(argb(top, alpha), argb(middle, alpha), argb(bottom, alpha + 8))).apply {
            cornerRadius = radius
            setStroke(strokeWidth.coerceAtLeast(1), if (dark) 0x70FFFFFF else 0xBFFFFFFF.toInt())
        }
        return RippleDrawable(ColorStateList.valueOf(ripple), base, Ui.rounded(-1, radius))
    }

    fun chip(fg: Int): Int = if (darkSurface(fg)) 0x30FFFFFF else 0x22000000
}
