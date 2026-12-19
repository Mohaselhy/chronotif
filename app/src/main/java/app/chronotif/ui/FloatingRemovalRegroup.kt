// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

/** Match unchanged row anchors across the listener's actual row reconciliation.
 * Replaced group IDs need not be retained as notification views. */
internal object FloatingRemovalRegroup {
    // A group-X clear may have transient replacements while its members
    // are being removed. Those rows must not own a second geometry clock.
    fun allowsReplacementCredit(continuingRemoval: Boolean, groupClearActive: Boolean): Boolean =
        continuingRemoval && !groupClearActive

    fun replacementBlocks(old: List<String>, next: List<String>): Map<String?, List<String>>? {
        val oldSet = old.toHashSet()
        val nextSet = next.toHashSet()
        if (old.filter { it in nextSet } != next.filter { it in oldSet }) return null
        val blocks = LinkedHashMap<String?, List<String>>()
        val inserted = ArrayList<String>()
        for (id in next) {
            if (id in oldSet) {
                if (inserted.isNotEmpty()) blocks[id] = inserted.toList()
                inserted.clear()
            } else inserted += id
        }
        if (inserted.isNotEmpty()) blocks[null] = inserted.toList()
        return blocks
    }

    /** A replacement occupies part of the vacated slot. Only the net
     * remaining extent should contract; never count the same height twice. */
    fun remainingGap(gaps: List<Int>, replacement: Int): List<Int> {
        var credit = replacement.coerceAtLeast(0)
        return gaps.map { height ->
            val h = height.coerceAtLeast(0)
            val used = minOf(h, credit)
            credit -= used
            h - used
        }
    }
}
