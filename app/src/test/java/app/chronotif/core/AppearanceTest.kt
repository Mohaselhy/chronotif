// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.core

import app.chronotif.core.Appearance.CardColour
import app.chronotif.core.Appearance.Style
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceTest {
    private val blue = 0x0A84FF

    @Test fun `the defaults are the look from before Appearance existed`() {
        assertEquals(
            Appearance.Cards(0xEB2C2C2E.toInt(), 0xC72C2C2E.toInt(), 0x99303032.toInt(), 0x66303032),
            Appearance.cards(dark = true, CardColour.NEUTRAL, blue, Appearance.OPACITY_DEFAULT),
        )
        assertEquals(
            Appearance.Cards(0xF2FAFAFC.toInt(), 0xD9F2F2F5.toInt(), 0xB3E6E6EA.toInt(), 0x80E6E6EA.toInt()),
            Appearance.cards(dark = false, CardColour.NEUTRAL, blue, Appearance.OPACITY_DEFAULT),
        )
        assertEquals(48, Appearance.blurDp(Appearance.BLUR_DEFAULT))
        assertEquals(0.2f, Appearance.dim(true, Appearance.DIM_BLURRED_DEFAULT, Appearance.DIM_PLAIN_DEFAULT))
        assertEquals(0.85f, Appearance.dim(false, Appearance.DIM_BLURRED_DEFAULT, Appearance.DIM_PLAIN_DEFAULT))
    }

    @Test fun `default settings are the Classic style`() {
        assertEquals(Style.CLASSIC, Style.of(
            Appearance.BLUR_DEFAULT, Appearance.DIM_BLURRED_DEFAULT, Appearance.DIM_PLAIN_DEFAULT, Appearance.OPACITY_DEFAULT,
            Appearance.Finish.FLAT,
        ))
    }

    @Test fun `every style is recognised from its own settings`() {
        for (s in Style.entries - Style.STOCK) assertEquals(s, Style.of(s.blur, s.dimBlurred, s.dimPlain, s.opacity, s.finish))
    }

    @Test fun `Stock is picked, never matched from numbers`() {
        val s = Style.STOCK
        assertEquals(Style.CLASSIC, Style.of(s.blur, s.dimBlurred, s.dimPlain, s.opacity, s.finish))
    }

    @Test fun `a slider moved under Glass stays Glass cards but Custom`() {
        val s = Style.GLASS
        assertNull(Style.of(s.blur - 10, s.dimBlurred, s.dimPlain, s.opacity, s.finish))
        assertNull(Style.of(s.blur, s.dimBlurred, s.dimPlain, s.opacity, Appearance.Finish.FLAT))
    }

    @Test fun `Stock is Glass on HyperOS 4 and later, Classic anywhere else`() {
        assertEquals(Style.GLASS, Appearance.stock(4))
        assertEquals(Style.GLASS, Appearance.stock(5))
        assertEquals(Style.CLASSIC, Appearance.stock(3))
        assertEquals(Style.CLASSIC, Appearance.stock(null))
    }

    @Test fun `HyperOS's version comes from its version name`() {
        assertEquals(4, Appearance.hyperOs("OS4.0"))
        assertEquals(3, Appearance.hyperOs("OS3.0.4.0.WOCMIXM"))
        assertNull(Appearance.hyperOs(""))
        assertNull(Appearance.hyperOs(null))
        assertNull(Appearance.hyperOs("V816"))
    }

    @Test fun `Glass cards are a thin veil over a blur and get a layer under it without one`() {
        val blurred = Appearance.glass(dark = true, overBlur = true)
        assertEquals(0, blurred.card.under)
        assertEquals(0x1A, blurred.card.veil ushr 24)
        val plain = Appearance.glass(dark = true, overBlur = false)
        assertEquals(0x80000000.toInt(), plain.card.under)
        // Earlier keeps the full layer under it, so its text reads as well as a New card's.
        assertEquals(plain.card.under, plain.receded.under)
        assertTrue((plain.receded.veil ushr 24) < (plain.card.veil ushr 24))
        // Light mode: a stronger veil, and a light layer under black text.
        val light = Appearance.glass(dark = false, overBlur = false)
        assertTrue((light.card.veil ushr 24) > (blurred.card.veil ushr 24))
        assertTrue(Appearance.luminance(light.card.under and 0xFFFFFF) > 0.5)
    }

    @Test fun `Stock's system card colour replaces the picked one and isn't tinted`() {
        val c = Appearance.cards(true, CardColour.TINTED, 0xFF0000, Appearance.OPACITY_DEFAULT, system = 0x112233)
        assertEquals(0xEB112233.toInt(), c.card)
    }

    @Test fun `moving a slider off a style makes it custom`() {
        val s = Style.FROSTED
        assertNull(Style.of(s.blur, s.dimBlurred, s.dimPlain, s.opacity - 5, s.finish))
        assertNull(Style.of(s.blur - 10, s.dimBlurred, s.dimPlain, s.opacity, s.finish))
    }

    @Test fun `Solid ignores the blurred dim, which it never uses`() {
        val s = Style.SOLID
        assertEquals(s, Style.of(s.blur, 55, s.dimPlain, s.opacity, s.finish))
    }

    @Test fun `opacity scales every card part and stops at fully opaque`() {
        val full = Appearance.cards(dark = false, CardColour.NEUTRAL, blue, 100)
        assertEquals(255, full.card ushr 24)
        val half = Appearance.cards(dark = true, CardColour.NEUTRAL, blue, 50)
        assertEquals(Appearance.scaleAlpha(0xEB, 50), half.card ushr 24)
        assertEquals(Appearance.scaleAlpha(0x66, 50), half.sliver2 ushr 24)
        // The colour itself doesn't change with opacity.
        assertEquals(0x2C2C2E, half.card and 0xFFFFFF)
    }

    @Test fun `tinted cards lean towards the accent, more in dark mode`() {
        val neutral = Appearance.cards(dark = true, CardColour.NEUTRAL, blue, 95).card and 0xFF
        val tinted = Appearance.cards(dark = true, CardColour.TINTED, blue, 95).card and 0xFF
        val light = Appearance.cards(dark = false, CardColour.TINTED, blue, 95).card
        assertEquals(Appearance.mix(0x2C2C2E, blue, 0.22f) and 0xFF, tinted)
        assert(tinted > neutral)
        assertEquals(Appearance.mix(0xFAFAFC, blue, 0.14f), light and 0xFFFFFF)
    }

    @Test fun `pure cards are white or black`() {
        assertEquals(0xFFFFFF, Appearance.cards(dark = false, CardColour.PURE, blue, 95).card and 0xFFFFFF)
        assertEquals(0x000000, Appearance.cards(dark = true, CardColour.PURE, blue, 95).card and 0xFFFFFF)
    }

    @Test fun `unknown saved keys fall back to the defaults`() {
        assertEquals(Appearance.Accent.WALLPAPER, Appearance.Accent.of("chartreuse"))
        assertEquals(CardColour.NEUTRAL, CardColour.of(null))
    }

    @Test fun `hsl makes the primaries`() {
        assertEquals(0xFF0000, Appearance.hsl(0f, 1f, 0.5f))
        assertEquals(0x00FF00, Appearance.hsl(120f, 1f, 0.5f))
        assertEquals(0x0000FF, Appearance.hsl(240f, 1f, 0.5f))
        assertEquals(0x808080, Appearance.hsl(77f, 0f, 0.5f))
    }

    @Test fun `text on the accent is white unless the accent is too light for it`() {
        assertEquals(0xFFFFFFFF.toInt(), Appearance.onAccent(0x0A84FF))
        assertEquals(0xFF000000.toInt(), Appearance.onAccent(0xFFE600))
    }

    @Test fun `no picked colour vanishes on a light or a dark card`() {
        for (hue in 0 until 360 step 15) for (v in listOf(0, 50, 100)) for (shade in listOf(0, 50, 100)) {
            val rgb = Appearance.Custom(hue, v, shade).rgb
            // Against Chronotif's light and dark Neutral cards.
            assertTrue("too near white: ${Integer.toHexString(rgb)}", Appearance.contrast(rgb, 0xFAFAFC) > 1.9)
            assertTrue("too near black: ${Integer.toHexString(rgb)}", Appearance.contrast(rgb, 0x2C2C2E) > 1.8)
        }
    }

    @Test fun `Shade looks equally bright whatever the hue`() {
        val blue = Appearance.luminance(Appearance.Custom(240, 100, 50).rgb)
        val yellow = Appearance.luminance(Appearance.Custom(60, 100, 50).rgb)
        assertEquals(blue, yellow, 0.01)
    }
}
