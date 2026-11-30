// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.core

/**
 * Definitions (ADR 0026): which typed text asks for a word's meanings, the dictionary keys to try
 * for it, and the entries the card shows. The dictionary itself is [app.chronotif.Dictionary].
 */
object Definitions {

    /** What the typed text asks for: [word], and whether it said so (`define …`) or is a bare word. */
    data class Ask(val word: String, val explicit: Boolean)

    enum class Pos(val code: String) {
        NOUN("n"), VERB("v"), ADJECTIVE("a"), ADVERB("r");

        companion object {
            fun of(code: String): Pos? = entries.firstOrNull { it.code == code }
        }
    }

    data class Sense(val definition: String, val example: String?)

    /** One part of speech of a word, its senses in WordNet's order (most common first). */
    data class Entry(val word: String, val pos: Pos, val ipa: String?, val senses: List<Sense>)

    /**
     * A word's [entries], the part of speech with the most senses first. [typed] is the form asked
     * about; it differs from [word] when it led there as an inflection (geese, ran, ice creams).
     */
    data class Found(val typed: String, val word: String, val entries: List<Entry>) {
        val inflected: Boolean get() = key(typed) != key(word)
    }

    /** Senses the card shows before "Show more". */
    const val SHOWN = 3

    /** Longest phrase looked up; WordNet's phrases rarely pass four words. */
    private const val MAX_WORDS = 4

    /** A bare word needs this many letters, so the first keystrokes of an app's name don't bring up "c" or "ma". */
    const val BARE_MIN_LETTERS = 3

    /** The dictionary's key for [text]; the build script's `key` must match. */
    fun key(text: String): String =
        text.replace('’', '\'').replace('‘', '\'').trim().split(WHITESPACE).joinToString(" ").lowercase()

    private val WHITESPACE = Regex("\\s+")
    private val WORD = Regex("^\\p{L}[\\p{L}'’.\\- ]*$")

    private val EXPLICIT = listOf(
        Regex("^define\\s+(.+)$"),
        Regex("^definition\\s+of\\s+(.+)$"),
        Regex("^(?:what\\s+is\\s+|what's\\s+|whats\\s+)?the\\s+meaning\\s+of\\s+(.+)$"),
        Regex("^meaning\\s+of\\s+(.+)$"),
        Regex("^what\\s+does\\s+(.+?)\\s+mean$"),
        Regex("^(.+?)\\s+(?:meaning|definition)$"),
    )

    /** What [query] asks to define, or null when it isn't a word or a request for one. */
    fun ask(query: String): Ask? {
        val q = key(query).trimEnd('?', '.', '!', ' ').replace('’', '\'')
        if (q.isEmpty()) return null
        for (r in EXPLICIT) {
            val m = r.matchEntire(q) ?: continue
            val word = m.groupValues[1].trim().trim('"', '\'', '“', '”').trim()
            return if (isWord(word)) Ask(word, explicit = true) else null
        }
        if (!isWord(q) || q.count(Char::isLetter) < BARE_MIN_LETTERS) return null
        return Ask(q, explicit = false)
    }

    private fun isWord(s: String) = s.isNotEmpty() && WORD.matches(s) && s.split(' ').size <= MAX_WORDS

    /**
     * WordNet's detachment rules (its "morphy"), for regular inflections the dictionary doesn't
     * list: cats → cat, boxes → box, walked → walk, making → make, bigger → big. Most likely first;
     * each is only a guess until the dictionary has it. For a phrase they apply to its last word.
     */
    fun bases(key: String): List<String> {
        val out = LinkedHashSet<String>()
        for ((suffix, ending) in DETACH) {
            if (key.length > suffix.length + 1 && key.endsWith(suffix)) {
                val base = key.dropLast(suffix.length) + ending
                if (base != key && base.last() != ' ') out += base
            }
        }
        // Doubled consonants: running → run, bigger → big, stopped → stop.
        for (suffix in listOf("ing", "ed", "er", "est")) {
            val stem = key.removeSuffix(suffix)
            if (stem != key && stem.length >= 3 && stem.last() == stem[stem.length - 2] && stem.last() !in "aeiou") {
                out += stem.dropLast(1)
            }
        }
        return out.toList()
    }

    private val DETACH = listOf(
        // Nouns.
        "ses" to "s", "xes" to "x", "zes" to "z", "ches" to "ch", "shes" to "sh", "men" to "man", "ies" to "y", "s" to "",
        // Verbs.
        "es" to "e", "es" to "", "ed" to "e", "ed" to "", "ing" to "e", "ing" to "",
        // Adjectives.
        "est" to "", "est" to "e", "er" to "", "er" to "e",
    )

    /** The parts of speech in the card's order: most senses first, ties in the usual noun, verb, adjective, adverb order. */
    fun order(entries: List<Entry>): List<Entry> =
        entries.sortedWith(compareByDescending<Entry> { it.senses.size }.thenBy { it.pos.ordinal })

    /** How many senses [entries] have between them, to tell whether "Show more" is needed. */
    fun total(entries: List<Entry>) = entries.sumOf { it.senses.size }
}
