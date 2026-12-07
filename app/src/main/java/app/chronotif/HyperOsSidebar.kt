// SPDX-License-Identifier: GPL-3.0-or-later

package app.chronotif

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings

/**
 * HyperOS's Sidebar (Side toolbox), which opens from a swipe and hold at the screen edge. From
 * HyperOS 4, while it's on, the launcher takes every Back swipe at the edges while the home screen
 * is in front and drops it, so Back can't close the panel there. Over an app, Back still works.
 * Android offers no way around it for an overlay window, so Settings says so instead.
 */
object HyperOsSidebar {
    /** HyperOS's Sidebar switch: 1 while it's on. */
    private const val SETTING = "global_dock_swipe_gesture_status"

    /** HyperOS's major version, from a build number such as OS4.0.1.0.XPSIDXM, or 0 elsewhere. */
    fun hyperOsVersion(build: String = Build.VERSION.INCREMENTAL): Int =
        Regex("^OS(\\d+)\\.").find(build)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    /** The Sidebar is on, on a HyperOS that drops Back over the home screen for it. */
    fun blocksBack(context: Context, build: String = Build.VERSION.INCREMENTAL): Boolean =
        hyperOsVersion(build) >= 4 && try {
            Settings.Global.getInt(context.contentResolver, SETTING, 0) == 1
        } catch (e: SecurityException) {
            false
        }

    /** The Side toolbox page, where the Sidebar switch is. */
    val settings: Intent = Intent()
        .setClassName("com.miui.securitycenter", "com.miui.dock.settings.DockSettingsActivity")
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
}
