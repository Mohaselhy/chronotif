// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif.ui

import android.content.Context
import android.os.Build
import android.view.Window
import android.view.WindowManager
import app.chronotif.Prefs
import app.chronotif.core.Appearance

/**
 * The Backdrop the Panel and Search lay over the screen: a blur and a dim, as set under
 * Appearance (ADR 0033). The lock-screen view has none; it sits on the wallpaper.
 */
object Backdrop {
    /**
     * Whether the phone blurs behind windows right now. Android 12+ only, and Android turns it
     * off at will, as Battery saver does, so it's asked at each use rather than kept.
     */
    fun offered(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 31 && context.getSystemService(WindowManager::class.java).isCrossWindowBlurEnabled

    /** Whether the Backdrop blurs: offered and not turned down to nothing. */
    fun blurs(context: Context): Boolean = Prefs.blur > 0 && offered(context)

    /** The blur radius in px. */
    fun radius(context: Context): Int = context.dp(Appearance.blurDp(Prefs.blur))

    /** How dark it is, 0 to 1, with or without a blur. */
    fun dim(blurs: Boolean): Float = Appearance.dim(blurs, Prefs.dimBlurred, Prefs.dimPlain)

    /** Blurs behind an activity's window as set; the dim stays the activity's own to draw. */
    fun blurBehind(window: Window): Boolean {
        val blurs = blurs(window.context)
        if (blurs) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply { blurBehindRadius = radius(window.context) }
        }
        return blurs
    }
}
