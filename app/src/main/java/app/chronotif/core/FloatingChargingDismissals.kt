// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.core

/** In-memory, notification-lifetime suppression for explicitly swiped charging info.
 * Does not change Android notification clearability or the native notification. */
internal class FloatingChargingDismissals {
    private val hidden = HashSet<String>()

    fun hide(key: String, chargingInfo: Boolean): Boolean = chargingInfo && hidden.add(key)
    fun isHidden(key: String, chargingInfo: Boolean): Boolean = chargingInfo && key in hidden
    fun onPosted(key: String, chargingInfo: Boolean) {
        if (!chargingInfo) hidden.remove(key)
    }
    fun remove(key: String) { hidden.remove(key) }
    fun clear() { hidden.clear() }

    companion object {
        // The reported English charging card contains a percentage and optional
        // time until full. Do not match low-battery, overheating, or other Running cards.
        private val status = Regex("""(?:100|[0-9]{1,2})\s*%\s*(?:\([0-9]+\s*(?:h|hr|hrs|m|min|mins|s|sec|secs)(?:\s+[0-9]+\s*(?:h|hr|hrs|m|min|mins|s|sec|secs))*\s+until full\))?""",
            RegexOption.IGNORE_CASE)

        fun isChargingInfo(kind: Kind, title: String?, text: String?): Boolean =
            kind == Kind.RUNNING && title?.trim()?.equals("Charging", ignoreCase = true) == true &&
                text != null && status.matches(text.trim())
    }
}
