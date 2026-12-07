// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.core

/** A visual dismissal only, scoped to this screen-on lock session and notification instance. */
class RunningSwipeSession {
    private val hidden = HashMap<String, Long>()

    fun hide(key: String, postedAt: Long) { hidden[key] = postedAt }
    fun isHidden(key: String, postedAt: Long): Boolean = hidden[key] == postedAt
    fun clear() = hidden.clear()

    companion object {
        /** Never hide a protected/system, call, media, or other special notification via this path. */
        fun eligible(modernAndroid: Boolean, ordinaryRunning: Boolean, ongoing: Boolean,
                     noClear: Boolean, ordinaryApp: Boolean, ordinaryCategory: Boolean,
                     fullScreen: Boolean): Boolean =
            modernAndroid && ordinaryRunning && ongoing && !noClear &&
                ordinaryApp && ordinaryCategory && !fullScreen
    }
}
