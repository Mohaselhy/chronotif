// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.core

/** Conservative decision for the existing notification actions.
 * This is not an Android authorization oracle and does not grant any permissions.
 */
internal object FloatingActionPolicy {
    enum class Block { PROFILE, SYSTEM, UNAVAILABLE, LOCAL_POLICY }

    /** Gmail's original read action may continue after native authentication
     * rather than require a second tap in the shade. Direct eligibility is unchanged. */
    fun gmailReadHandoff(packageName: String, markAsRead: Boolean, title: String): Boolean =
        packageName == "com.google.android.gm" &&
            (markAsRead || title.trim().equals("Mark as read", ignoreCase = true))

    /** A running app's own stop action can continue after native authentication.
     * Never infer that the entire app can be force-stopped or stop it by package name. */
    fun runningCloseHandoff(running: Boolean, title: String): Boolean =
        running && title.trim().lowercase(java.util.Locale.ROOT) in setOf("close", "stop", "exit", "quit")

    /** Installer X may publish its completion action as Done, OK or Close, even
     * when the notification is not classified as Running. This selects
     * native authentication only; all original intent checks still apply. */
    fun installerXCompletionHandoff(packageName: String, title: String): Boolean =
        packageName == "com.rosan.installer.x.revived" &&
            title.trim().lowercase(java.util.Locale.ROOT) in setOf("done", "ok", "close")

    /** Samsung Health's original reminder actions only. Eligible background
     * intents may use the established direct path; protected actions still use
     * native authentication. Never infer an action or relabel Skip. */
    fun samsungHealthReminderHandoff(packageName: String, title: String): Boolean =
        packageName == "com.sec.android.app.shealth" &&
            title.trim().lowercase(java.util.Locale.ROOT) in setOf("take", "snooze")

    fun isSamsungClock(packageName: String): Boolean =
        packageName == "com.sec.android.app.clockpackage"

    /** Only the Clock's own explicit dismiss button; not notification clearing. */
    fun samsungClockDismiss(packageName: String, title: String): Boolean =
        isSamsungClock(packageName) &&
            title.trim().lowercase(java.util.Locale.ROOT) in setOf("dismiss", "dismiss alarm")

    fun showCollapsedClockDismiss(packageName: String, title: String, openPile: Boolean,
        redacted: Boolean, hasIntent: Boolean): Boolean =
        openPile && !redacted && hasIntent && samsungClockDismiss(packageName, title)

    fun useNativeUnlock(platformNeedsUnlock: Boolean, eligibleAfterUnlock: Boolean,
        gmailReadHandoff: Boolean = false): Boolean =
        eligibleAfterUnlock && (platformNeedsUnlock || gmailReadHandoff)

    /** Narrow scope for user-tapped, app-authored actions demonstrated in the native shade.
     * Gmail's specific read label is accepted when its semantic hint is missing.
     * ClearSMS's original Delete action is an explicit broadcast; only its exact
     * package, label and broadcast type qualify for the existing action path.
     * The caller still checks profile, visibility, authentication, creator and intent type.
     */
    fun knownBenignAction(packageName: String, markAsRead: Boolean, title: String,
        ongoing: Boolean, service: Boolean, broadcast: Boolean = false): Boolean =
        markAsRead ||
            gmailReadHandoff(packageName, markAsRead, title) ||
            (packageName == "app.clearsms" && broadcast &&
                title.trim().equals("Delete", ignoreCase = true)) ||
            (packageName == "com.termux" && ongoing && service && title == "Exit") ||
            // Explicit original reminder action, never an automatic record.
            // block() still enforces every independent platform/intent guard.
            ((broadcast || service) && samsungHealthReminderHandoff(packageName, title)) ||
            ((broadcast || service) && samsungClockDismiss(packageName, title)) ||
            // Verified upstream completion button: Done sends the app's own
            // Finish broadcast, not an install, launch, or privilege request.
            // The independent platform authentication/profile/creator guards
            // in block() still apply, and activities are never eligible here.
            (packageName == "com.rosan.installer.x.revived" && broadcast &&
                title.trim().equals("Done", ignoreCase = true))

    /** Eligibility for opening a composer only; sending still requires native unlock. */
    fun whatsAppReplyCandidate(packageName: String, singleTextInput: Boolean,
        noDataOnlyInput: Boolean, mutable: Boolean, background: Boolean,
        sameProfile: Boolean, sameCreator: Boolean): Boolean =
        packageName == "com.whatsapp" && singleTextInput && noDataOnlyInput &&
            mutable && background && sameProfile && sameCreator

    fun block(sameProfile: Boolean, requiresAuthentication: Boolean, hasRemoteInput: Boolean,
        hasIntent: Boolean, sameCreator: Boolean, backgroundOnly: Boolean,
        media: Boolean, secure: Boolean, knownBenignAction: Boolean = false): Block? = when {
        !sameProfile -> Block.PROFILE
        requiresAuthentication || hasRemoteInput -> Block.SYSTEM
        !hasIntent -> Block.UNAVAILABLE
        !sameCreator || !backgroundOnly -> Block.SYSTEM
        !media && secure && !knownBenignAction -> Block.LOCAL_POLICY
        else -> null
    }
}
