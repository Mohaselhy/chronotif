// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import app.chronotif.Prefs

/** Chronotif's animation lengths, stretched by the Animation speed setting. */
internal object Motion {
    /** [base], the length at Quick, at the speed the user picked. */
    fun ms(base: Long): Long = (base * Prefs.animationFactor).toLong()
}
