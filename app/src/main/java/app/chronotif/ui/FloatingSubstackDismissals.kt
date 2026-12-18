// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

/** Presentation-only handoff for an explicitly dismissed folded substack.
 * Android's actual notification state remains authoritative. A replacement
 * entry under the same key is never suppressed, even during the handoff. */
internal class FloatingSubstackDismissals<T : Any> {
    private data class Pending<T>(val entry: T, val ticket: Any)
    private val pending = HashMap<String, Pending<T>>()

    fun track(key: String, entry: T, ticket: Any) {
        pending[key] = Pending(entry, ticket)
    }

    fun hides(key: String, live: T): Boolean {
        val old = pending[key] ?: return false
        if (old.entry === live) return true
        pending.remove(key)
        return false
    }

    fun finish(ticket: Any): Boolean =
        pending.entries.removeAll { it.value.ticket === ticket }
}
