// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import kotlin.math.roundToInt

/** Conditional lower-card anchor; all distances are in the same viewport pixels. */
internal object FloatingLowerOpeningAnchor {
    fun lowerCard(compactHeight: Int, bottomGap: Int, viewportHeight: Int): Boolean =
        compactHeight > 0 && viewportHeight > 0 &&
            bottomGap > -compactHeight &&
            // Measure the compact card's center within the visible stack.
            // Only the final tenth qualifies, even if a middle card overflows.
            20L * bottomGap + 10L * compactHeight <= 2L * viewportHeight

    fun needsAnchor(compactHeight: Int, targetHeight: Int, bottomGap: Int,
        viewportHeight: Int): Boolean =
        lowerCard(compactHeight, bottomGap, viewportHeight) &&
            targetHeight > compactHeight &&
            targetHeight - compactHeight > bottomGap.coerceAtLeast(0)

    // An already clipped compact card is brought fully inside progressively,
    // not by an initial jump. Reversal returns to the original gap.
    fun gap(startGap: Int, compactHeight: Int, targetHeight: Int, liveHeight: Int): Int {
        if (startGap >= 0 || targetHeight <= compactHeight) return startGap
        val progress = ((liveHeight - compactHeight).toFloat() /
            (targetHeight - compactHeight)).coerceIn(0f, 1f)
        return (startGap * (1f - progress)).roundToInt()
    }
}
