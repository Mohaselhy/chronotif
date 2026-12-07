// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import org.robolectric.RuntimeEnvironment
import app.chronotif.Prefs
import app.chronotif.core.Appearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Glass finish and the Stock Style (ADR 0035). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GlassFinishTest {
    private val app = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        Prefs.init(app)
        app.getSharedPreferences("chronotif", 0).edit().clear().commit()
    }

    @Test fun `a new install's cards are Flat Classic`() {
        assertEquals(Appearance.Style.CLASSIC, Prefs.style)
        assertTrue(Palette(app, overBlur = true).card(10f) is GradientDrawable)
    }

    @Test fun `the Glass Style draws Glass cards with a layer under them only where nothing is blurred`() {
        Prefs.applyStyle(Appearance.Style.GLASS)
        assertEquals(Appearance.Style.GLASS, Prefs.style)
        assertTrue(Palette(app, overBlur = true).card(10f) is GlassDrawable)
        assertTrue((Palette(app, overBlur = true).pressableCard(10f) as RippleDrawable).getDrawable(0) is GlassDrawable)
        assertEquals(0, Palette(app, overBlur = true).glass!!.card.under)
        assertNotEquals(0, Palette(app, overBlur = false).glass!!.card.under)
    }

    @Test fun `moving a slider under Glass makes it Custom and keeps the Glass cards`() {
        Prefs.applyStyle(Appearance.Style.GLASS)
        Prefs.blur = 60
        assertEquals(null, Prefs.style)
        assertEquals(Appearance.Finish.GLASS, Prefs.finish)
    }

    @Test fun `Stock off HyperOS is Classic in the phone's card colour until something is changed`() {
        Prefs.applyStyle(Appearance.Style.STOCK)
        assertEquals(Appearance.Style.STOCK, Prefs.style)
        assertEquals(Appearance.BLUR_DEFAULT, Prefs.blur)
        assertTrue(Prefs.systemCardColour)
        // A card colour picked under Stock is the user's own again, and Stock gives way.
        Prefs.cardColour = Appearance.CardColour.PURE
        assertFalse(Prefs.stock)
        assertFalse(Prefs.systemCardColour)
        assertEquals(Appearance.Style.CLASSIC, Prefs.style)
    }
}
