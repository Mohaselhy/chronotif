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
        ))
    }

    @Test fun `every style is recognised from its own settings`() {
        for (s in Style.entries) assertEquals(s, Style.of(s.blur, s.dimBlurred, s.dimPlain, s.opacity))
    }

    @Test fun `moving a slider off a style makes it custom`() {
        val s = Style.FROSTED
        assertNull(Style.of(s.blur, s.dimBlurred, s.dimPlain, s.opacity - 5))
        assertNull(Style.of(s.blur - 10, s.dimBlurred, s.dimPlain, s.opacity))
    }

    @Test fun `Solid ignores the blurred dim, which it never uses`() {
        val s = Style.SOLID
        assertEquals(s, Style.of(s.blur, 55, s.dimPlain, s.opacity))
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
