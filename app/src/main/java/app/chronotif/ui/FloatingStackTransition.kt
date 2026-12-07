// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.ui

import android.animation.ValueAnimator
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * A window-sized layout switch must not resize the Android window on every
 * animation frame. Fade the old live list out, switch once, wait for a stable
 * measured window, then fade the new live list in. No snapshots or translation.
 */
internal class FloatingStackTransition(private val view: View) {
    private var generation = 0
    private val location = IntArray(2)

    fun run(valid: () -> Boolean, change: () -> Unit, finished: () -> Unit,
        immediate: Boolean = false) {
        cancel()
        val token = generation
        fun current() = generation == token && view.isAttachedToWindow && valid()
        if (!current()) return
        if (!ValueAnimator.areAnimatorsEnabled() || view.height <= 0) {
            change()
            if (current()) finished()
            return
        }
        fun switchLayout() {
                if (!current()) return
                // The window and its children can now change size without a visible jump.
                view.alpha = 0f
                change()
                if (!current()) return
                view.requestLayout()
                var previousY = Int.MIN_VALUE
                var previousHeight = -1
                var stable = 0
                var frames = 0
                fun settle() {
                    if (!current()) return
                    view.getLocationOnScreen(location)
                    val y = location[1]
                    val height = view.height
                    val ready = !view.isLayoutRequested && height > 0
                    stable = if (ready && y == previousY && height == previousHeight) stable + 1 else 0
                    previousY = y
                    previousHeight = height
                    frames++
                    if (stable < 2 && frames < 12) {
                        view.postOnAnimation { settle() }
                        return
                    }
                    view.animate().alpha(1f).setDuration(Motion.ms(145L))
                        .setInterpolator(DecelerateInterpolator(1.6f))
                        .withEndAction {
                            if (current()) {
                                view.alpha = 1f
                                finished()
                            }
                        }.start()
                }
                view.postOnAnimation { settle() }
        }
        // Confirmed removals (including privacy removals) must not wait for
        // a fade-out: replace the live rows in this very call.
        if (immediate) switchLayout()
        else view.animate().alpha(0f).setDuration(Motion.ms(65L))
            .setInterpolator(DecelerateInterpolator())
            .withEndAction { switchLayout() }.start()
    }

    fun cancel() {
        generation++
        view.animate().withEndAction(null).cancel()
        view.alpha = 1f
    }
}
