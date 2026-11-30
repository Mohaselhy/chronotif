// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.core

import app.chronotif.core.Definitions.Ask
import app.chronotif.core.Definitions.Entry
import app.chronotif.core.Definitions.Pos
import app.chronotif.core.Definitions.Sense
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DefinitionsTest {

    @Test fun explicitFormsAskForTheWord() {
        for (q in listOf(
            "define serendipity", "Define Serendipity", "define serendipity?", "definition of serendipity",
            "meaning of serendipity", "the meaning of serendipity", "what is the meaning of serendipity",
            "what's the meaning of serendipity", "what does serendipity mean", "What does serendipity mean?",
            "serendipity meaning", "serendipity definition", "define \"serendipity\"",
        )) assertEquals(q, Ask("serendipity", explicit = true), Definitions.ask(q))
    }

    @Test fun aPhraseCanBeAsked() {
        assertEquals(Ask("ice cream", explicit = true), Definitions.ask("define ice  cream"))
        assertEquals(Ask("give up", explicit = false), Definitions.ask("give up"))
    }

    @Test fun aBareWordIsAskedWithoutSayingSo() {
        assertEquals(Ask("serendipity", explicit = false), Definitions.ask("Serendipity"))
        assertEquals(Ask("don't", explicit = false), Definitions.ask("don’t"))
    }

    @Test fun theFirstLettersOfAnAppNameAskNothing() {
        assertNull(Definitions.ask("c"))
        assertNull(Definitions.ask("ma"))
        assertEquals(Ask("map", explicit = false), Definitions.ask("map"))
        // An explicit ask can be short.
        assertEquals(Ask("ox", explicit = true), Definitions.ask("define ox"))
    }

    @Test fun numbersSumsAndLongTextAreNotWords() {
        assertNull(Definitions.ask("12*7.5+3"))
        assertNull(Definitions.ask("100 usd"))
        assertNull(Definitions.ask("klik bca 2"))
        assertNull(Definitions.ask("define 42"))
        assertNull(Definitions.ask("one two three four five"))
        assertNull(Definitions.ask("   "))
    }

    @Test fun theKeyIgnoresCaseSpacingAndCurlyApostrophes() {
        assertEquals("ice cream", Definitions.key("  Ice   Cream "))
        assertEquals("don't", Definitions.key("Don’t"))
    }

    @Test fun regularInflectionsLeadToTheirBase() {
        assertTrue(Definitions.bases("cats").contains("cat"))
        assertTrue(Definitions.bases("boxes").contains("box"))
        assertEquals("fly", Definitions.bases("flies").first())
        assertTrue(Definitions.bases("walked").contains("walk"))
        assertTrue(Definitions.bases("making").contains("make"))
        assertTrue(Definitions.bases("running").contains("run"))
        assertTrue(Definitions.bases("bigger").contains("big"))
        assertTrue(Definitions.bases("ice creams").contains("ice cream"))
        assertTrue("Too short to strip", Definitions.bases("is").isEmpty())
    }

    @Test fun thePartOfSpeechWithMostSensesComesFirst() {
        fun e(pos: Pos, n: Int) = Entry("run", pos, null, List(n) { Sense("s$it", null) })
        assertEquals(listOf(Pos.VERB, Pos.NOUN), Definitions.order(listOf(e(Pos.NOUN, 16), e(Pos.VERB, 41))).map { it.pos })
        assertEquals("Ties keep noun, verb, adjective, adverb", listOf(Pos.NOUN, Pos.ADJECTIVE),
            Definitions.order(listOf(e(Pos.ADJECTIVE, 4), e(Pos.NOUN, 4))).map { it.pos })
    }

    @Test fun anInflectedAskSaysSo() {
        assertTrue(Definitions.Found("geese", "goose", emptyList()).inflected)
        assertTrue(!Definitions.Found("Goose", "goose", emptyList()).inflected)
    }

    @Test fun anExplicitAskIsAnAnswer() {
        val numbers = Numbers(java.util.Locale.US)
        assertEquals(Answer.Define("serendipity"), Answer.of("define serendipity", numbers))
        assertNull("A bare word shows lower down, not as the answer", Answer.of("serendipity", numbers))
    }
}
