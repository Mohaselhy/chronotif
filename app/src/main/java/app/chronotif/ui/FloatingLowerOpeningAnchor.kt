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

    /** Project ordinary bottom-gravity wrap before deciding whether to scroll.
     * A fitting card gets the smallest final correction; oversized cards align
     * their top with the safe viewport, leaving remaining content below. */
    fun visibleGap(compactHeight: Int, targetHeight: Int, startGap: Int,
        startViewport: Int, safeViewport: Int, liveHeight: Int,
        bottomAnchor: Boolean): Int? {
        if (compactHeight <= 0 || targetHeight <= 0 || startViewport <= 0 ||
            safeViewport <= 0 || liveHeight <= 0) return null
        val growth = targetHeight - compactHeight
        val wrapRoom = (safeViewport - startViewport).coerceAtLeast(0)
        fun naturalGap(cardHeight: Int): Int {
            val delta = cardHeight - compactHeight
            return startGap - delta + minOf(delta.coerceAtLeast(0), wrapRoom)
        }
        val projected = naturalGap(targetHeight)
        val finalGap = when {
            targetHeight > safeViewport -> safeViewport - targetHeight
            bottomAnchor && growth > startGap.coerceAtLeast(0) && projected < 0 ->
                startGap.coerceIn(0, safeViewport - targetHeight)
            else -> projected.coerceIn(0, safeViewport - targetHeight)
        }
        if (finalGap == projected) return null
        val progress = if (growth == 0) 1f else
            ((liveHeight - compactHeight).toFloat() / growth).coerceIn(0f, 1f)
        return naturalGap(liveHeight) + ((finalGap - projected) * progress).roundToInt()
    }

    // An already clipped compact card is brought fully inside progressively,
    // not by an initial jump. Reversal returns to the original gap.
    fun gap(startGap: Int, compactHeight: Int, targetHeight: Int, liveHeight: Int): Int {
        if (startGap >= 0 || targetHeight <= compactHeight) return startGap
        val progress = ((liveHeight - compactHeight).toFloat() /
            (targetHeight - compactHeight)).coerceIn(0f, 1f)
        return (startGap * (1f - progress)).roundToInt()
    }
}
