// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import app.chronotif.core.Appearance
import android.graphics.drawable.RippleDrawable
import app.chronotif.Prefs

/** Lightweight glass-inspired material. No wallpaper capture, live blur, or overlay changes. */
internal object FloatingGlass {
    fun backgroundRgb(): Int? = FloatingCardAppearance.rgb(Prefs.floatingBackgroundColour)
    private fun customRgb(): Int? = backgroundRgb() ?: FloatingCardAppearance.rgb(Prefs.floatingGlassColour)

    fun solidColour(fallback: Int): Int = if (Prefs.floatingSamsungStyle)
        FloatingCardAppearance.samsungSurface(backgroundRgb() ?: 0x2F2F2F, Prefs.floatingSamsungOpacity)
        else FloatingCardAppearance.surfaceColour(fallback, backgroundRgb())

    fun text(default: Int): Int {
        val selected = FloatingCardAppearance.rgb(Prefs.floatingTextColour)
        val glassRgb = if (Prefs.floatingCardShape == 3) customRgb() else backgroundRgb()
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

    /** Only custom Liquid Glass cards may use live transparent compositing. */
    fun liveEnabled(): Boolean = !Prefs.floatingSamsungStyle &&
        Prefs.floatingCardShape == 3 && Prefs.floatingLiveGlass

    fun liveBackground(radius: Float, fg: Int, ripple: Int): RippleDrawable {
        val dark = darkSurface(fg)
        val rgb = customRgb() ?: if (dark) 0x25282C else 0xE5E6E8
        val alpha = FloatingCardAppearance.opacityAlpha(Prefs.floatingLiveTint)
        fun argb(color: Int) = (alpha shl 24) or (color and 0xFFFFFF)
        val fill = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(argb(FloatingCardAppearance.mixRgb(rgb, 0xFFFFFF, 9)), argb(rgb),
                argb(FloatingCardAppearance.mixRgb(rgb, 0, 9)))).apply { cornerRadius = radius }
        val strength = Prefs.floatingLiveRim
        val rim = Appearance.Glass(0, 0,
            FloatingCardAppearance.withOpacity(if (dark) 0xAAFFFFFF.toInt() else 0xCCFFFFFF.toInt(), strength),
            FloatingCardAppearance.withOpacity(0x26FFFFFF, strength),
            FloatingCardAppearance.withOpacity(0x33FFFFFF, strength))
        val edge = GlassDrawable(rim, radius,
            (android.content.res.Resources.getSystem().displayMetrics.density * .9f).coerceAtLeast(1f))
        return RippleDrawable(ColorStateList.valueOf(ripple), LayerDrawable(arrayOf(fill, edge)), Ui.rounded(-1, radius))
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
        // Keep the existing fill and opacity; reuse upstream rim/glow as an optional layer.
        val surface = if (Prefs.floatingEnhancedGlass) {
            val rim = Appearance.Glass(0, 0,
                if (dark) 0x66FFFFFF else 0x99FFFFFF.toInt(),
                0x18FFFFFF, 0x1FFFFFFF)
            val edge = GlassDrawable(rim, radius,
                (android.content.res.Resources.getSystem().displayMetrics.density * 0.75f).coerceAtLeast(1f))
            LayerDrawable(arrayOf(base, edge))
        } else base
        return RippleDrawable(ColorStateList.valueOf(ripple), surface, Ui.rounded(-1, radius))
    }

    /** The collapsed pile hint follows the selected glass material, without adding opacity. */
    fun pilePeekColour(fg: Int, fallback: Int, layer: Int = 0): Int {
        val strength = if (layer == 0) 100 else 80
        if (liveEnabled()) {
            val rgb = customRgb() ?: if (darkSurface(fg)) 0x25282C else 0xE5E6E8
            val alpha = FloatingCardAppearance.opacityAlpha(Prefs.floatingLiveTint)
            return FloatingCardAppearance.withOpacity((alpha shl 24) or
                FloatingCardAppearance.customRearRgb(rgb, layer), strength)
        }
        backgroundRgb()?.let { rgb ->
            val alpha = if (Prefs.floatingSamsungStyle) FloatingCardAppearance.opacityAlpha(Prefs.floatingSamsungOpacity)
                else if (Prefs.floatingCardShape == 3) surfaceAlpha() else fallback ushr 24
            val tint = FloatingCardAppearance.customRearRgb(rgb, layer)
            return FloatingCardAppearance.withOpacity((alpha shl 24) or tint, strength)
        }
        if (Prefs.floatingCardShape != 3) {
            val colour = if (layer == 0)
                (fallback and 0xFF000000.toInt()) or FloatingCardAppearance.mixRgb(fallback, 0xFFFFFF, 15)
            else fallback
            return FloatingCardAppearance.withOpacity(colour, strength)
        }
        val rgb = customRgb()?.let { FloatingCardAppearance.mixRgb(it, 0, 9) }
            ?: if (darkSurface(fg)) {
                if (Prefs.floatingGlassTint == 1) 0x142535 else 0x17191C
            } else {
                if (Prefs.floatingGlassTint == 1) 0xC5D6E6 else 0xCDD0D4
            }
        // The first rear card is a lighter tint, not extra transparency.
        // Leave the third card's original colour and alpha unchanged.
        val tint = if (layer == 0) {
            val middle = customRgb() ?: if (darkSurface(fg)) {
                if (Prefs.floatingGlassTint == 1) 0x203244 else 0x25282C
            } else {
                if (Prefs.floatingGlassTint == 1) 0xD9E7F1 else 0xE5E6E8
            }
            FloatingCardAppearance.mixRgb(middle, 0xFFFFFF, 15)
        } else rgb
        return FloatingCardAppearance.withOpacity((surfaceAlpha() shl 24) or tint, strength)
    }

    fun chip(fg: Int): Int = if (darkSurface(fg)) 0x30FFFFFF else 0x22000000
}
