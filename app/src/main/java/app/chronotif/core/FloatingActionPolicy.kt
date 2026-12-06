// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.core

/** Existing Stage 8P policy expressed as a pure decision for exhaustive unit tests.
 * This is not an Android authorization oracle and does not grant any permissions.
 */
internal object FloatingActionPolicy {
    enum class Block { PROFILE, SYSTEM, UNAVAILABLE, LOCAL_POLICY }

    fun block(sameProfile: Boolean, requiresAuthentication: Boolean, hasRemoteInput: Boolean,
        hasIntent: Boolean, sameCreator: Boolean, backgroundOnly: Boolean,
        media: Boolean, secure: Boolean): Block? = when {
        !sameProfile -> Block.PROFILE
        requiresAuthentication || hasRemoteInput -> Block.SYSTEM
        !hasIntent -> Block.UNAVAILABLE
        !sameCreator || !backgroundOnly -> Block.SYSTEM
        !media && secure -> Block.LOCAL_POLICY
        else -> null
    }
}
