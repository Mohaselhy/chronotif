// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

/** Presentation-only correlation of an explicit action with a listener-confirmed
 * removal. Never suppress a still-live notification or retry an action. */
internal class FloatingActionRemovalRequests {
    private val deadlines = HashMap<String, Long>()

    fun record(key: String, now: Long) { deadlines[key] = now + 2000L }
    fun forget(key: String) { deadlines.remove(key) }
    fun clear() { deadlines.clear() }

    fun confirmed(now: Long, missing: (String) -> Boolean): Set<String> {
        val removed = HashSet<String>()
        val iterator = deadlines.iterator()
        while (iterator.hasNext()) {
            val (key, deadline) = iterator.next()
            if (now > deadline) iterator.remove()
            else if (missing(key)) {
                removed += key
                iterator.remove()
            }
        }
        return removed
    }

    companion object {
        fun surfaceFraction(height: Int, original: Int): Float =
            if (original <= 0) 0f else (height.toFloat() / original).coerceIn(0f, 1f)
    }
}
