// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.app.Application
import android.content.Context
import app.chronotif.core.Definitions.Pos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DictionaryTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun setup() {
        Prefs.init(context)
        Prefs.definitions = true
        DictionaryFixture.install(context)
    }

    @Test fun aWordHasItsSensesInOrderWithExamplesAndPronunciation() {
        val found = Dictionary.lookup(context, "Bank")!!
        assertEquals("bank", found.word)
        assertFalse(found.inflected)
        assertEquals(listOf(Pos.NOUN, Pos.VERB), found.entries.map { it.pos })
        val noun = found.entries.first()
        assertEquals("bæŋk", noun.ipa)
        assertEquals("sloping land beside a body of water", noun.senses.first().definition)
        assertEquals("they pulled the canoe up on the bank", noun.senses.first().example)
        assertEquals(4, noun.senses.size)
    }

    @Test fun anIrregularFormLeadsToItsWord() {
        val found = Dictionary.lookup(context, "geese")!!
        assertEquals("goose", found.word)
        assertEquals("geese", found.typed)
        assertEquals("run", Dictionary.lookup(context, "ran")!!.word)
    }

    @Test fun aRegularFormLeadsToItsWord() {
        assertEquals("cat", Dictionary.lookup(context, "cats")!!.word)
        assertEquals("run", Dictionary.lookup(context, "running")!!.word)
        assertEquals("ice cream", Dictionary.lookup(context, "ice creams")!!.word)
    }

    @Test fun anUnknownWordHasNothing() {
        assertNull(Dictionary.lookup(context, "chronotif"))
    }

    @Test fun nothingIsLookedUpWhileOff() {
        Prefs.definitions = false
        assertNull(Dictionary.lookup(context, "bank"))
        assertEquals(Dictionary.State.OFF, Dictionary.state())
    }

    @Test fun turningOffDeletesTheDictionary() {
        Dictionary.lookup(context, "bank")
        Dictionary.turnOff(context)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        // The deletion runs on the background lane.
        val dir = File(context.noBackupFilesDir, "definitions")
        repeat(100) { if (dir.exists()) Thread.sleep(10) }
        assertFalse(dir.exists())
        assertFalse(Prefs.definitions)
    }
}
