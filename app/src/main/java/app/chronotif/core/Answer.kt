// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.core

/** Search's answer card (ADR 0008, ADR 0023, ADR 0026): at most one answer per query, checked in this order. */
sealed interface Answer {
    data class Math(val value: Double) : Answer
    data class Converted(val conversion: Units.Conversion) : Answer
    data class Time(val place: WorldClock.Place) : Answer
    /** Converted once rates are at hand; see [app.chronotif.ExchangeRates]. */
    data class Currency(val query: app.chronotif.core.Money.Query) : Answer
    /** A timer or alarm to set, which only a tap or Go does. */
    data class Clock(val command: ClockCommand) : Answer
    /**
     * An explicit ask for a word's meanings (`define …`, ADR 0026), looked up off the main thread by
     * Search. A bare word is a Definition too, but shows below Files, not here.
     */
    data class Define(val word: String) : Answer

    companion object {
        fun of(query: String, numbers: Numbers): Answer? {
            if (query.isBlank()) return null
            ClockCommand.parse(query)?.let { return Clock(it) }
            Definitions.ask(query)?.takeIf { it.explicit }?.let { return Define(it.word) }
            WorldClock.place(query)?.let { return Time(it) }
            Money.parse(query, numbers)?.let { return Currency(it) }
            Units.convert(query, numbers)?.let { return Converted(it) }
            // "0812-3456-7890" is a phone number, not a sum.
            if (TypedNumber.of(query) != null) return null
            Calc.evaluate(query, numbers)?.let { return Math(it) }
            return null
        }

        /** Math shows up to 10 significant digits; conversions 6, which is more than any of them is accurate to. */
        const val MATH_DIGITS = 10
        const val UNIT_DIGITS = 6

        /** "2 h ahead" etc.: how far [zoneOffsetSeconds] is from [hereOffsetSeconds], in minutes. */
        fun minutesAhead(hereOffsetSeconds: Int, zoneOffsetSeconds: Int): Int = (zoneOffsetSeconds - hereOffsetSeconds) / 60
    }
}
