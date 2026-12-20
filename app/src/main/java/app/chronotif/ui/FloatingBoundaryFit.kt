// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

/** A legal resting offset has both viewport edges outside row interiors.
 * Never resize the safe window, compress cards, or hide a scrollable row. */
internal object FloatingBoundaryFit {
    data class Row(val top: Int, val bottom: Int)

    fun target(rows: List<Row>, viewport: Int, range: Int, scroll: Int, limit: Int): Int {
        if (viewport <= 0 || range <= 0 || limit <= 0 || rows.isEmpty()) return scroll
        val current = scroll.coerceIn(0, range)
        // Keep both absolute endpoints available, including an oversized row.
        if (current == 0 || current == range) return current
        val low = (current - limit).coerceAtLeast(0)
        val high = (current + limit).coerceAtMost(range)
        val candidates = mutableSetOf(current, low, high)
        for (row in rows) {
            candidates += row.top
            candidates += row.bottom
            candidates += row.top - viewport
            candidates += row.bottom - viewport
        }
        fun cuts(edge: Int) = rows.any { edge > it.top && edge < it.bottom }
        return candidates.asSequence().filter { it in low..high }
            .filter { !cuts(it) && !cuts(it + viewport) }
            .minWithOrNull(compareBy<Int> { kotlin.math.abs(it - current) }.thenBy { it })
            ?: current
    }
}
