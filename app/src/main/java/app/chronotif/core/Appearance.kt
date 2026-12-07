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

    /** How a card's surface is drawn, apart from its colour and opacity (ADR 0035). */
    enum class Finish(val key: String) {
        FLAT("flat"),
        /** A thin light veil with a bright rim and a soft glow inside the edge, in place of the card colour. */
        GLASS("glass"),
        ;

        companion object {
            fun of(key: String?) = entries.firstOrNull { it.key == key } ?: FLAT
        }
    }

    /** A starting point that sets the Backdrop, card opacity and Card finish at once. */
    enum class Style(
        val key: String, val blur: Int, val dimBlurred: Int, val dimPlain: Int, val opacity: Int,
        val finish: Finish = Finish.FLAT,
    ) {
        CLASSIC("classic", BLUR_DEFAULT, DIM_BLURRED_DEFAULT, DIM_PLAIN_DEFAULT, OPACITY_DEFAULT),
        // Its numbers are [stock]'s for the phone, worked out each time they're used; these are
        // Classic's, for anything that reads them before then.
        STOCK("stock", BLUR_DEFAULT, DIM_BLURRED_DEFAULT, DIM_PLAIN_DEFAULT, OPACITY_DEFAULT),
        // HyperOS 4's shade: a strong blur under a medium dim, so colours behind stay vivid
        // through the veil. Card opacity isn't used under Glass; 60 only tells this Style apart.
        GLASS("glass", 100, 25, 80, 60, Finish.GLASS),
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
             * The Style these settings match, or null for Custom. Stock is never matched: it's
             * picked, not a set of numbers. A Style without blur never uses the blurred dim, so
             * it isn't compared.
             */
            fun of(blur: Int, dimBlurred: Int, dimPlain: Int, opacity: Int, finish: Finish): Style? = entries.firstOrNull {
                it != STOCK && it.blur == blur && it.opacity == opacity && it.dimPlain == dimPlain &&
                    it.finish == finish && (it.blur == 0 || it.dimBlurred == dimBlurred)
            }
        }
    }

    /**
     * What Stock stands for on a phone running HyperOS [hyperOs] (null for any other system):
     * only looks checked on a real phone are copied (ADR 0035). HyperOS 4's shade is glass;
     * everything else gets Classic, in the phone's system card colours.
     */
    fun stock(hyperOs: Int?): Style = if (hyperOs != null && hyperOs >= 4) Style.GLASS else Style.CLASSIC

    /** HyperOS's major version from `ro.mi.os.version.name` ("OS4.0" is 4), or null on any other system. */
    fun hyperOs(versionName: String?): Int? =
        versionName?.let { Regex("""^OS(\d+)""").find(it.trim())?.groupValues?.get(1)?.toIntOrNull() }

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

    /**
     * The cards' colours. [system] is the phone's own card colour, used in place of [colour]
     * when Stock asks for it; its shades follow Neutral's.
     */
    fun cards(dark: Boolean, colour: CardColour, accent: Int, opacity: Int, system: Int? = null): Cards {
        val base = when {
            system != null -> Cards(
                withAlpha(system, if (dark) 0xEB else 0xF2), withAlpha(system, if (dark) 0xC7 else 0xD9),
                withAlpha(system, 0x99), withAlpha(system, if (dark) 0x66 else 0x80),
            )
            colour == CardColour.PURE -> if (dark) {
                Cards(0xEB000000.toInt(), 0xC7000000.toInt(), 0x991A1A1A.toInt(), 0x661A1A1A)
            } else {
                Cards(0xF2FFFFFF.toInt(), 0xD9FFFFFF.toInt(), 0xB3EDEDED.toInt(), 0x80EDEDED.toInt())
            }
            dark -> Cards(0xEB2C2C2E.toInt(), 0xC72C2C2E.toInt(), 0x99303032.toInt(), 0x66303032)
            else -> Cards(0xF2FAFAFC.toInt(), 0xD9F2F2F5.toInt(), 0xB3E6E6EA.toInt(), 0x80E6E6EA.toInt())
        }
        // Dark cards need more of the accent to show it; light ones turn pastel quickly.
        val tint = if (system == null && colour == CardColour.TINTED) (if (dark) 0.22f else 0.14f) else 0f
        fun one(c: Int) = withAlpha(mix(c, accent, tint), scaleAlpha(c ushr 24, opacity))
        return Cards(one(base.card), one(base.receded), one(base.sliver1), one(base.sliver2))
    }

    /**
     * A Glass surface's colours as ARGB (ADR 0035): [under] (0 for none) and the [veil] fill it,
     * the [rim] at the top and bottom edges fading to [rimSide] along the sides, and the [glow]
     * just inside the rim.
     */
    data class Glass(val under: Int, val veil: Int, val rim: Int, val rimSide: Int, val glow: Int)

    /** Glass for a whole card, an Earlier one, and the two slivers under a stack. */
    data class GlassCards(val card: Glass, val receded: Glass, val sliver1: Glass, val sliver2: Glass)

    /**
     * Glass in light or [dark] mode, over a blur or not. Over a blur the veil is thin, so the
     * cards are lighter than the gaps between them, as HyperOS 4's are. Without one (the
     * lock-screen view, or Battery saver) a layer under the veil keeps the text readable over a
     * sharp wallpaper or app: dark under white text, light under black. In light mode the veil
     * and rim are stronger, so a card doesn't vanish into a light blur.
     */
    fun glass(dark: Boolean, overBlur: Boolean): GlassCards {
        val under = when {
            overBlur -> 0
            dark -> 0x80000000.toInt()
            else -> 0x99F2F2F5.toInt()
        }
        val card = if (dark) {
            Glass(under, 0x1AFFFFFF, 0x73FFFFFF, 0x26FFFFFF, 0x1FFFFFFF)
        } else {
            Glass(under, 0x66FFFFFF, 0xCCFFFFFF.toInt(), 0x59FFFFFF, 0x33FFFFFF)
        }
        fun faded(g: Glass, f: Float) = Glass(
            g.under, withAlpha(g.veil, ((g.veil ushr 24) * f).roundToInt()),
            withAlpha(g.rim, ((g.rim ushr 24) * f).roundToInt()), withAlpha(g.rimSide, ((g.rimSide ushr 24) * f).roundToInt()),
            withAlpha(g.glow, ((g.glow ushr 24) * f).roundToInt()),
        )
        // Earlier and the slivers recede as the flat cards do. The layer under the veil keeps its
        // strength: it's what makes the text readable.
        return GlassCards(card, faded(card, 0.85f), faded(card, 0.65f), faded(card, 0.45f))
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

    /**
     * A colour at a Material 3 [tone] (L*, 0 black to 100 white) in [seed]'s hue, for Settings'
     * palette when it's built from the Accent colour (ADR 0037). The tone fixes the luminance, so
     * two roles' contrast depends only on their tones, never on the seed: a light or dark accent
     * gets the same readable pairs. Hue and chroma are OKLCH's, whose hue holds as the tone changes
     * (in CIELAB, blue drifts to purple as it lightens). [chroma] defaults to the seed's, cut to what
     * sRGB can show at that tone; [neutral] gives the faintly tinted greys behind and between rows.
     */
    fun tone(seed: Int, tone: Int, neutral: Neutral? = null): Int {
        val (_, a, b) = oklab(seed)
        val seedChroma = kotlin.math.hypot(a, b)
        val hue = kotlin.math.atan2(b, a)
        // A greyish accent makes grey Settings rather than a tint it never had.
        val chroma = neutral?.let { it.chroma * minOf(1.0, seedChroma / NEUTRAL_FULL_FROM) } ?: seedChroma
        val target = yFromLstar(tone.toDouble())
        if (target <= 0.0) return 0xFF000000.toInt()
        if (target >= 1.0) return 0xFFFFFFFF.toInt()
        val ca = kotlin.math.cos(hue)
        val sa = kotlin.math.sin(hue)
        // The lightness that gives the tone's luminance at chroma c; null when sRGB can't show it.
        fun at(c: Double): DoubleArray? {
            var lo = 0.0
            var hi = 1.0
            repeat(24) {
                val mid = (lo + hi) / 2
                val rgb = linearFromOklab(mid, c * ca, c * sa)
                if (0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2] < target) lo = mid else hi = mid
            }
            val rgb = linearFromOklab((lo + hi) / 2, c * ca, c * sa)
            return rgb.takeIf { v -> v.all { it in -GAMUT_SLACK..1 + GAMUT_SLACK } }
        }
        val linear = at(chroma) ?: run {
            // The most chroma sRGB shows at this tone: halve towards it.
            var lo = 0.0
            var hi = chroma
            var best = at(0.0)!!
            repeat(16) {
                val mid = (lo + hi) / 2
                val v = at(mid)
                if (v != null) { best = v; lo = mid } else hi = mid
            }
            best
        }
        fun ch(v: Double): Int {
            val x = v.coerceIn(0.0, 1.0)
            val e = if (x <= 0.0031308) 12.92 * x else 1.055 * Math.pow(x, 1 / 2.4) - 0.055
            return (e * 255).roundToInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (ch(linear[0]) shl 16) or (ch(linear[1]) shl 8) or ch(linear[2])
    }

    /** How much colour Settings' greys take from the accent, as Material 3's neutral palettes do. */
    enum class Neutral(val chroma: Double) {
        /** Surfaces, rows and text. */
        NEUTRAL(0.012),
        /** Secondary text, outlines and off switches: a touch more. */
        VARIANT(0.02),
    }

    /** An accent at least this vivid (OKLCH chroma) tints the greys fully; a greyer one less. */
    private const val NEUTRAL_FULL_FROM = 0.08

    /** Rounding at the edge of sRGB, so a colour on it still counts as inside. */
    private const val GAMUT_SLACK = 0.0005

    /** WCAG relative luminance (CIE Y, 0 to 1) at L* [lstar]. */
    fun yFromLstar(lstar: Double): Double {
        val f = (lstar + 16) / 116
        return if (lstar > 8) f * f * f else lstar / 903.2963
    }

    /** OKLab L, a and b of an RGB colour. */
    fun oklab(rgb: Int): Triple<Double, Double, Double> {
        fun lin(shift: Int): Double {
            val v = ((rgb shr shift) and 0xFF) / 255.0
            return if (v <= 0.04045) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        }
        val r = lin(16)
        val g = lin(8)
        val b = lin(0)
        val l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return Triple(
            0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
            1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
            0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
        )
    }

    /** Linear sRGB (unclamped, so out-of-gamut shows as below 0 or above 1) from OKLab. */
    private fun linearFromOklab(lightness: Double, a: Double, b: Double): DoubleArray {
        val l = lightness + 0.3963377774 * a + 0.2158037573 * b
        val m = lightness - 0.1055613458 * a - 0.0638541728 * b
        val s = lightness - 0.0894841775 * a - 1.2914855480 * b
        val l3 = l * l * l
        val m3 = m * m * m
        val s3 = s * s * s
        return doubleArrayOf(
            4.0767416621 * l3 - 3.3077115913 * m3 + 0.2309699292 * s3,
            -1.2684380046 * l3 + 2.6097574011 * m3 - 0.3413193965 * s3,
            -0.0041960863 * l3 - 0.7034186147 * m3 + 1.7076147010 * s3,
        )
    }
}
