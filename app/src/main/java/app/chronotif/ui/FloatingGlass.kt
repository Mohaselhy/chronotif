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

    fun groupBaseRgb(fallback: Int, fg: Int): Int = when {
        Prefs.floatingSamsungStyle -> FloatingCardAppearance.rgb(Prefs.floatingSamsungStackColour) ?: solidColour(fallback)
        Prefs.floatingCardShape == 3 -> customRgb() ?: if (darkSurface(fg)) 0x25282C else 0xE5E6E8
        else -> solidColour(fallback)
    }

    fun liveBackground(radius: Float, fg: Int, ripple: Int, groupRgb: Int? = null): RippleDrawable {
        val dark = darkSurface(fg)
        val rgb = groupRgb ?: customRgb() ?: if (dark) 0x25282C else 0xE5E6E8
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

    fun background(radius: Float, fg: Int, ripple: Int, groupRgb: Int? = null): RippleDrawable {
        val dark = darkSurface(fg)
        val cool = Prefs.floatingGlassTint == 1
        val custom = groupRgb ?: customRgb()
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

    /** Change only geometry of existing material layers, including the ripple mask.
     * The refraction shader and material colours remain the same instance. */
    fun updateRadius(drawable: android.graphics.drawable.Drawable?, radius: Float): Boolean {
        return when (drawable) {
            is GradientDrawable -> { drawable.cornerRadius = radius; true }
            is GlassDrawable -> { drawable.updateUniformRadius(radius); true }
            is LayerDrawable -> {
                var supported = true
                for (i in 0 until drawable.numberOfLayers) {
                    if (!updateRadius(drawable.getDrawable(i), radius)) supported = false
                }
                supported
            }
            else -> false
        }
    }

    /** Rear layers follow the card hue, with a lighter tint and progressively lower alpha. */
    fun pilePeekColour(fg: Int, fallback: Int, layer: Int = 0, groupRgb: Int? = null): Int {
        val dark = darkSurface(fg)
        val cool = Prefs.floatingGlassTint == 1
        val originalSurface = when {
            liveEnabled() -> (FloatingCardAppearance.opacityAlpha(Prefs.floatingLiveTint) shl 24) or
                (customRgb() ?: if (dark) 0x25282C else 0xE5E6E8)
            Prefs.floatingSamsungStyle -> fallback
            Prefs.floatingCardShape == 3 -> (surfaceAlpha() shl 24) or
                (customRgb() ?: if (dark) {
                    if (cool) 0x203244 else 0x25282C
                } else {
                    if (cool) 0xD9E7F1 else 0xE5E6E8
                })
            else -> solidColour(fallback)
        }
        val surface = FloatingCardAppearance.surfaceColour(originalSurface, groupRgb)
        if (Prefs.floatingSamsungStyle) {
            // Native-style low-contrast rear lips: follow the selected card
            // hue instead of brightening it into prominent white bands.
            val tint = FloatingCardAppearance.mixRgb(surface, 0, if (layer == 0) 8 else 15)
            return FloatingCardAppearance.withOpacity(
                (surface and 0xFF000000.toInt()) or tint, if (layer == 0) 85 else 70)
        }
        val tint = FloatingCardAppearance.mixRgb(surface, 0xFFFFFF, if (layer == 0) 22 else 34)
        return FloatingCardAppearance.withOpacity(
            (surface and 0xFF000000.toInt()) or tint, if (layer == 0) 45 else 28)
    }

    fun chip(fg: Int): Int = if (darkSurface(fg)) 0x30FFFFFF else 0x22000000
}
