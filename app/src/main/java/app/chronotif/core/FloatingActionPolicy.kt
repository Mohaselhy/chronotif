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

    fun useNativeUnlock(platformNeedsUnlock: Boolean, eligibleAfterUnlock: Boolean,
        gmailReadHandoff: Boolean = false): Boolean =
        eligibleAfterUnlock && (platformNeedsUnlock || gmailReadHandoff)

    /** Original reminder controls, not event deletion or arbitrary calendar actions.
     * The caller must still enforce every independent guard in block(). */
    private fun calendarReminder(packageName: String, title: String, broadcast: Boolean, service: Boolean): Boolean =
        (broadcast || service) &&
            packageName in setOf("com.samsung.android.calendar", "com.google.android.calendar", "com.android.calendar") &&
            title.trim().lowercase(java.util.Locale.ROOT) in setOf("snooze", "dismiss")

    /** Samsung's own finite postponement action, never update installation or disabling updates.
     * Android's independent authentication, creator, profile and intent guards still apply. */
    fun softwareUpdateReminder(packageName: String, title: String): Boolean =
        packageName in setOf("com.wssyncmldm", "com.sec.android.soagent") &&
            title.trim().lowercase(java.util.Locale.ROOT) in
                setOf("remind me in 24 hrs", "remind me in 24 hours")

    /** Restore R21K's explicit Samsung Health reminder routing. Skip is a distinct
     * original action: never translate it into Snooze or infer a medication record.
     * Every independent platform, profile, creator and visibility guard still applies. */
    fun samsungHealthReminderHandoff(packageName: String, title: String): Boolean =
        packageName == "com.sec.android.app.shealth" &&
            title.trim().lowercase(java.util.Locale.ROOT) in setOf("take", "snooze", "skip")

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
            calendarReminder(packageName, title, broadcast, service) ||
            ((broadcast || service) && softwareUpdateReminder(packageName, title)) ||
            ((broadcast || service) && samsungHealthReminderHandoff(packageName, title)) ||
            (packageName == "app.clearsms" && broadcast &&
                title.trim().equals("Delete", ignoreCase = true)) ||
            (packageName == "com.termux" && ongoing && service && title == "Exit") ||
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
