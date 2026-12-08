// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.core

/** Volatile foreground package only; never a history, text, or window-content store. */
internal class ForegroundExclusions {
    private var activePackage: String? = null

    fun observe(packageName: String, activity: Boolean, keyguard: Boolean = false) {
        if (keyguard) reset()
        else if (activity) activePackage = packageName
    }

    fun reset() { activePackage = null }

    fun suppresses(enabled: Boolean, selected: Set<String>): Boolean =
        enabled && activePackage?.let { it in selected } == true
}
