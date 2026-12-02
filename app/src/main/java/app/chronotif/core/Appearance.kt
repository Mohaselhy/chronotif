// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.core

import kotlin.math.roundToInt

/**
 * Appearance (ADR 0033): the Style, Backdrop, card opacity and colours, as plain numbers so the
 * colour math is tested without Android. Every default reproduces the look from before the
 * Appearance page, colour for colour.
 */
object Appearance {
    /** The blur at 100%. The default 50% is the 48 dp the Panel always had. */
    const val BLUR_MAX_DP = 96
    const val BLUR_DEFAULT = 50
    const val BLUR_STEP = 10

    /** The dim over a blur: a light tint, like the stock shade, so what's behind keeps its brightness. */
    const val DIM_BLURRED_DEFAULT = 20
    /** The dim without a blur: deep, so a sharp app behind doesn't compete with the list. */
    const val DIM_PLAIN_DEFAULT = 85
    const val DIM_MAX = 90
    const val DIM_STEP = 5

    // Below 40%, a card's text over a busy app can't be read even with a blur.
    const val OPACITY_MIN = 40
    const val OPACITY_MAX = 100
    /** The opacity the original card colours were made at; [card] scales from here. */
    const val OPACITY_DEFAULT = 95
    const val OPACITY_STEP = 5

    /** A starting point that sets the Backdrop and card opacity at once. */
    enum class Style(val key: String, val blur: Int, val dimBlurred: Int, val dimPlain: Int, val opacity: Int) {
        CLASSIC("classic", BLUR_DEFAULT, DIM_BLURRED_DEFAULT, DIM_PLAIN_DEFAULT, OPACITY_DEFAULT),
        // See-through cards over a strong blur. Without a blur, the dim stays deep enough to read through them.
        FROSTED("frosted", 100, 10, 70, 60),
        SOLID("solid", 0, DIM_BLURRED_DEFAULT, DIM_PLAIN_DEFAULT, 100),
        // Very see-through cards over a light blur: the most of what's behind stays readable.
        CLEAR("clear", 20, 5, 75, 45),
        // The strongest blur with no dim, so the screen behind turns to soft bright colour.
        SOFT("soft", 100, 0, 80, 80),
        // A strong blur under a heavy dim: dark and calm whatever is behind.
        DEEP("deep", 70, 50, 90, 85),
        // No blur, a deep dim and see-through cards, like tinted glass.
        SMOKED("smoked", 0, DIM_BLURRED_DEFAULT, 90, 70),
        // A light blur, no dim and opaque cards: what's behind keeps its brightness.
        BRIGHT("bright", 30, 0, 80, 100),
        ;

        companion object {
            /**
             * The Style these settings match, or null for Custom. A Style without blur never uses
             * the blurred dim, so it isn't compared.
             */
            fun of(blur: Int, dimBlurred: Int, dimPlain: Int, opacity: Int): Style? = entries.firstOrNull {
                it.blur == blur && it.opacity == opacity && it.dimPlain == dimPlain &&
                    (it.blur == 0 || it.dimBlurred == dimBlurred)
            }
        }
    }

    /**
     * The highlight colour: the wallpaper's (Material You), a fixed one ([rgb]), or one made with
     * the colour picker ([Custom]). [rgb] is null for the first and last.
     */
    enum class Accent(val key: String, val rgb: Int?) {
        WALLPAPER("wallpaper", null),
        BLUE("blue", 0x0A84FF),
        GREEN("green", 0x30D158),
        ORANGE("orange", 0xFF9F0A),
        RED("red", 0xFF453A),
        PURPLE("purple", 0xBF5AF2),
        CUSTOM("custom", null),
        ;

        companion object {
            fun of(key: String?) = entries.firstOrNull { it.key == key } ?: WALLPAPER
        }
    }

    enum class CardColour(val key: String) {
        /** Chronotif's own grey-white or dark grey. */
        NEUTRAL("neutral"),
        /** The neutral card with some of the accent colour mixed in. */
        TINTED("tinted"),
        /** Pure white in light mode, pure black in dark mode. */
        PURE("pure"),
        ;

        companion object {
            fun of(key: String?) = entries.firstOrNull { it.key == key } ?: NEUTRAL
        }
    }

    /**
     * A colour from the picker: [hue] in degrees, [vividness] and [shade] in percent. Shade sets
     * how bright the colour looks, from [LUMINANCE_MIN] to [LUMINANCE_MAX], rather than HSL
     * lightness: at one lightness pure blue is near black and yellow near white. Within that
     * range no pick vanishes on a light card or a dark one. Text on it is black or white by
     * [onAccent].
     */
    data class Custom(val hue: Int, val vividness: Int, val shade: Int) {
        val rgb: Int get() {
            val target = LUMINANCE_MIN + (LUMINANCE_MAX - LUMINANCE_MIN) * shade / 100.0
            val h = hue.toFloat()
            val s = vividness / 100f
            // Luminance rises with lightness for a fixed hue and saturation, so halve towards it.
            var lo = 0f
            var hi = 1f
            repeat(20) {
                val mid = (lo + hi) / 2
                if (luminance(hsl(h, s, mid)) < target) lo = mid else hi = mid
            }
            return hsl(h, s, (lo + hi) / 2)
        }

        companion object {
            val DEFAULT = Custom(hue = 200, vividness = 80, shade = 50)
        }
    }

    /** The darkest a picked colour looks: still clear of a dark card. */
    const val LUMINANCE_MIN = 0.09
    /** The brightest: still clear of a light card. */
    const val LUMINANCE_MAX = 0.45

    /** RGB from hue (degrees), saturation and lightness (0 to 1). */
    fun hsl(h: Float, s: Float, l: Float): Int {
        val c = (1 - kotlin.math.abs(2 * l - 1)) * s
        val hp = ((h % 360f) + 360f) % 360f / 60f
        val x = c * (1 - kotlin.math.abs(hp % 2 - 1))
        val (r, g, b) = when (hp.toInt()) {
            0 -> Triple(c, x, 0f)
            1 -> Triple(x, c, 0f)
            2 -> Triple(0f, c, x)
            3 -> Triple(0f, x, c)
            4 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val m = l - c / 2
        fun ch(v: Float) = ((v + m) * 255).roundToInt().coerceIn(0, 255)
        return (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }

    /** WCAG relative luminance of an RGB colour, 0 to 1. */
    fun luminance(rgb: Int): Double {
        fun ch(shift: Int): Double {
            val v = ((rgb shr shift) and 0xFF) / 255.0
            return if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * ch(16) + 0.7152 * ch(8) + 0.0722 * ch(0)
    }

    fun contrast(a: Int, b: Int): Double {
        val x = luminance(a)
        val y = luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    /**
     * Text and icons on [accent], for counts and Send buttons: white, as on most phones' accent
     * buttons, unless the accent is too light for it (contrast under 3:1, WCAG's bar for bold
     * text and icons); then black.
     */
    fun onAccent(accent: Int): Int =
        if (contrast(accent, 0xFFFFFF) >= 3.0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()

    /** A card's colours as ARGB: whole, receded (Earlier), and the two slivers under a stack. */
    data class Cards(val card: Int, val receded: Int, val sliver1: Int, val sliver2: Int)

    fun cards(dark: Boolean, colour: CardColour, accent: Int, opacity: Int): Cards {
        val base = when (colour) {
            CardColour.PURE -> if (dark) {
                Cards(0xEB000000.toInt(), 0xC7000000.toInt(), 0x991A1A1A.toInt(), 0x661A1A1A)
            } else {
                Cards(0xF2FFFFFF.toInt(), 0xD9FFFFFF.toInt(), 0xB3EDEDED.toInt(), 0x80EDEDED.toInt())
            }
            else -> if (dark) {
                Cards(0xEB2C2C2E.toInt(), 0xC72C2C2E.toInt(), 0x99303032.toInt(), 0x66303032)
            } else {
                Cards(0xF2FAFAFC.toInt(), 0xD9F2F2F5.toInt(), 0xB3E6E6EA.toInt(), 0x80E6E6EA.toInt())
            }
        }
        // Dark cards need more of the accent to show it; light ones turn pastel quickly.
        val tint = if (colour == CardColour.TINTED) (if (dark) 0.22f else 0.14f) else 0f
        fun one(c: Int) = withAlpha(mix(c, accent, tint), scaleAlpha(c ushr 24, opacity))
        return Cards(one(base.card), one(base.receded), one(base.sliver1), one(base.sliver2))
    }

    /** An alpha made at [OPACITY_DEFAULT], at [opacity] instead. */
    fun scaleAlpha(alpha: Int, opacity: Int): Int =
        (alpha * opacity.toFloat() / OPACITY_DEFAULT).roundToInt().coerceIn(0, 255)

    /** [a]'s colour moved [t] of the way to [b]'s, keeping [a]'s alpha. */
    fun mix(a: Int, b: Int, t: Float): Int {
        if (t <= 0f) return a
        fun ch(shift: Int) = (((a shr shift) and 0xFF) * (1 - t) + ((b shr shift) and 0xFF) * t).roundToInt()
        return (a and 0xFF000000.toInt()) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    fun withAlpha(c: Int, alpha: Int): Int = (alpha shl 24) or (c and 0xFFFFFF)

    /** The blur radius in dp for a blur setting in percent. */
    fun blurDp(blur: Int): Int = BLUR_MAX_DP * blur.coerceIn(0, 100) / 100

    /** How dark the Backdrop is, 0 to 1: the dim kept for a blurred or an unblurred one. */
    fun dim(blurs: Boolean, dimBlurred: Int, dimPlain: Int): Float = (if (blurs) dimBlurred else dimPlain) / 100f
}
