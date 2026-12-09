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

    fun useNativeUnlock(platformNeedsUnlock: Boolean, eligibleAfterUnlock: Boolean,
        gmailReadHandoff: Boolean = false): Boolean =
        eligibleAfterUnlock && (platformNeedsUnlock || gmailReadHandoff)

    /** Narrow scope for user-tapped, app-authored actions demonstrated in the native shade.
     * Gmail's specific read label is accepted when its semantic hint is missing.
     * The caller still checks profile, visibility, authentication, creator and intent type.
     */
    fun knownBenignAction(packageName: String, markAsRead: Boolean, title: String,
        ongoing: Boolean, service: Boolean): Boolean =
        markAsRead ||
            gmailReadHandoff(packageName, markAsRead, title) ||
            (packageName == "com.termux" && ongoing && service && title == "Exit")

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
