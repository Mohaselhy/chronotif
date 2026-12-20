// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.core

/** Volatile window/pane state only. No notification or screen-content storage. */
internal class NativeShadeState {
    enum class Pane { SHADE, QUICK_SETTINGS, LOCK, UNKNOWN }
    private var pane = Pane.UNKNOWN
    private var systemDismissAvailable = false
    val open: Boolean get() = systemDismissAvailable || pane == Pane.SHADE || pane == Pane.QUICK_SETTINGS

    fun observe(next: Pane, disappeared: Boolean = false) {
        if (next == Pane.UNKNOWN) return
        if (disappeared) {
            if (pane == next) pane = Pane.UNKNOWN
        } else pane = next
    }

    /** Availability is a positive signal only; AOSP may omit this action on keyguard. */
    fun systemAction(available: Boolean) { systemDismissAvailable = available }

    fun reset() {
        pane = Pane.UNKNOWN
        systemDismissAvailable = false
    }

    companion object {
        fun explicitClass(name: String): Pane {
            val n = name.substringAfterLast('.')
            return when (n) {
                // Do not include the shared keyguard/shade window or generic
                // layout containers: they are also present on the lockscreen.
                "NotificationShadePanel", "NotificationShade" -> Pane.SHADE
                "QSPanel", "QSFragment", "QuickSettingsPanel", "QuickSettingsContainer",
                "SecQSPanel", "SecQuickSettingsPanel", "QuickPanel", "QuickPanelView" -> Pane.QUICK_SETTINGS
                "KeyguardStatusView", "KeyguardClockSwitch", "KeyguardHostView",
                "KeyguardStatusBarView", "KeyguardRootView" -> Pane.LOCK
                else -> Pane.UNKNOWN
            }
        }
    }
}
