// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.core

import org.junit.Assert.*
import org.junit.Test
import app.chronotif.core.FloatingActionPolicy.Block

class FloatingActionPolicyTest {
    private fun block(sameProfile: Boolean = true, auth: Boolean = false,
        reply: Boolean = false, intent: Boolean = true, creator: Boolean = true,
        background: Boolean = true, media: Boolean = false, secure: Boolean = true) =
        FloatingActionPolicy.block(sameProfile, auth, reply, intent, creator, background, media, secure)

    @Test fun ordinaryExternalActionOnSecureLockRemainsSystemOnly() =
        assertEquals(Block.LOCAL_POLICY, block())

    @Test fun differentProfileNeverEligible() =
        assertEquals(Block.PROFILE, block(sameProfile = false, media = true, secure = false))

    @Test fun authenticationAlwaysRequiredWhenRequested() =
        assertEquals(Block.SYSTEM, block(auth = true, media = true, secure = false))

    @Test fun remoteInputIsNotAPlainAction() =
        assertEquals(Block.SYSTEM, block(reply = true, media = true, secure = false))

    @Test fun missingIntentFailsClosed() =
        assertEquals(Block.UNAVAILABLE, block(intent = false))

    @Test fun wrongCreatorNeverEligible() =
        assertEquals(Block.SYSTEM, block(creator = false, media = true, secure = false))

    @Test fun activityOrUnknownTypeIsNotBackgroundAction() =
        assertEquals(Block.SYSTEM, block(background = false, media = true, secure = false))

    @Test fun existingMediaPathStillEligible() = assertNull(block(media = true))

    @Test fun existingNonSecurePathStillEligible() = assertNull(block(secure = false))

    @Test fun exhaustivePolicyMatrixPreservesAllExistingGuards() {
        for (mask in 0 until 256) {
            fun bit(n: Int) = mask and (1 shl n) != 0
            val decision = block(bit(0), bit(1), bit(2), bit(3), bit(4), bit(5), bit(6), bit(7))
            val allowed = bit(0) && !bit(1) && !bit(2) && bit(3) &&
                bit(4) && bit(5) && (bit(6) || !bit(7))
            assertEquals("Combination $mask", allowed, decision == null)
        }
    }
}
