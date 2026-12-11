// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.core

import org.junit.Assert.*
import org.junit.Test
import app.chronotif.core.FloatingActionPolicy.Block

class FloatingActionPolicyTest {
    private fun block(sameProfile: Boolean = true, auth: Boolean = false,
        reply: Boolean = false, intent: Boolean = true, creator: Boolean = true,
        background: Boolean = true, media: Boolean = false, secure: Boolean = true,
        knownBenignAction: Boolean = false) =
        FloatingActionPolicy.block(sameProfile, auth, reply, intent, creator, background, media, secure, knownBenignAction)

    @Test fun nativeUnlockRoutingUsesPlatformMetadataAndEligibility() {
        assertTrue(FloatingActionPolicy.useNativeUnlock(true, true))
        assertFalse(FloatingActionPolicy.useNativeUnlock(false, true))
        assertFalse(FloatingActionPolicy.useNativeUnlock(true, false))
        assertFalse(FloatingActionPolicy.useNativeUnlock(false, false))
    }

    @Test fun gmailReadHandoffIsNarrowAndStillRequiresEligibleNativeUnlock() {
        val read = FloatingActionPolicy.gmailReadHandoff("com.google.android.gm", false, "Mark as read")
        assertTrue(read)
        assertTrue(FloatingActionPolicy.gmailReadHandoff("com.google.android.gm", true, "Read"))
        assertFalse(FloatingActionPolicy.gmailReadHandoff("com.google.android.gm", false, "Delete"))
        assertFalse(FloatingActionPolicy.gmailReadHandoff("example.other", false, "Mark as read"))
        assertTrue(FloatingActionPolicy.useNativeUnlock(false, true, read))
        assertFalse(FloatingActionPolicy.useNativeUnlock(false, false, read))
        assertEquals(Block.LOCAL_POLICY, block())
    }

    @Test fun runningCloseUsesNativeUnlockAndDoesNotExpandDirectPolicy() {
        assertTrue(FloatingActionPolicy.runningCloseHandoff(true, "Close"))
        assertTrue(FloatingActionPolicy.runningCloseHandoff(true, " STOP "))
        assertTrue(FloatingActionPolicy.runningCloseHandoff(true, "Exit"))
        assertFalse(FloatingActionPolicy.runningCloseHandoff(false, "Close"))
        assertFalse(FloatingActionPolicy.runningCloseHandoff(true, "Stop all"))
        assertFalse(FloatingActionPolicy.runningCloseHandoff(true, "Open"))
        assertTrue(FloatingActionPolicy.useNativeUnlock(false, true, true))
        assertFalse(FloatingActionPolicy.useNativeUnlock(false, false, true))
        assertEquals(Block.LOCAL_POLICY, block())
    }

    @Test fun installerXCompletionUsesNativeAuthenticationRegardlessOfNotificationKind() {
        val pkg = "com.rosan.installer.x.revived"
        for (label in listOf("Done", " DONE ", "done", "OK", "Close", " CLOSE ")) {
            assertTrue(FloatingActionPolicy.installerXCompletionHandoff(pkg, label))
            assertTrue(FloatingActionPolicy.useNativeUnlock(false, true,
                FloatingActionPolicy.installerXCompletionHandoff(pkg, label)))
            assertFalse(FloatingActionPolicy.useNativeUnlock(false, false,
                FloatingActionPolicy.installerXCompletionHandoff(pkg, label)))
            assertFalse(FloatingActionPolicy.installerXCompletionHandoff("example.other", label))
        }
        assertFalse(FloatingActionPolicy.installerXCompletionHandoff(pkg, "Close all"))
        assertFalse(FloatingActionPolicy.installerXCompletionHandoff(pkg, "Install"))
        assertFalse(FloatingActionPolicy.installerXCompletionHandoff(pkg, "Open"))
        assertFalse(FloatingActionPolicy.installerXCompletionHandoff(pkg, "Done all"))
        assertEquals(Block.LOCAL_POLICY, block())
        assertEquals(Block.SYSTEM, block(auth = true))
    }

    @Test fun installerXDoneOnlyAllowsOriginalBackgroundCompletionWhenNotAuthRequired() {
        fun known(pkg: String = "com.rosan.installer.x.revived", title: String = "Done",
            broadcast: Boolean = true) =
            FloatingActionPolicy.knownBenignAction(pkg, false, title, false, false, broadcast)
        assertTrue(known())
        assertTrue(known(title = " DONE "))
        assertFalse(known(broadcast = false))
        assertFalse(known(pkg = "example.other"))
        assertFalse(known(title = "Install"))
        assertFalse(known(title = "Open"))
        assertFalse(known(title = "Done all"))
        assertFalse(known(title = "Close"))
        assertNull(block(knownBenignAction = known()))
        assertEquals(Block.SYSTEM, block(auth = true, knownBenignAction = known()))
        assertEquals(Block.SYSTEM, block(reply = true, knownBenignAction = known()))
        assertEquals(Block.SYSTEM, block(creator = false, knownBenignAction = known()))
        assertEquals(Block.SYSTEM, block(background = false, knownBenignAction = known()))
        assertEquals(Block.PROFILE, block(sameProfile = false, knownBenignAction = known()))
        assertEquals(Block.UNAVAILABLE, block(intent = false, knownBenignAction = known()))
    }

    @Test fun calendarReminderActionsRetainAllIndependentGuards() {
        fun known(pkg: String, title: String, broadcast: Boolean = true, service: Boolean = false) =
            FloatingActionPolicy.knownBenignAction(pkg, false, title, false, service, broadcast)
        for (pkg in listOf("com.samsung.android.calendar", "com.google.android.calendar", "com.android.calendar")) {
            for (label in listOf("Snooze", "Dismiss", " SNOOZE ")) {
                val reminder = known(pkg, label)
                assertTrue(reminder)
                assertTrue(known(pkg, label, broadcast = false, service = true))
                assertFalse(known(pkg, label, broadcast = false))
                assertNull(block(knownBenignAction = reminder))
                assertEquals(Block.SYSTEM, block(auth = true, knownBenignAction = reminder))
                assertEquals(Block.SYSTEM, block(reply = true, knownBenignAction = reminder))
                assertEquals(Block.SYSTEM, block(creator = false, knownBenignAction = reminder))
                assertEquals(Block.SYSTEM, block(background = false, knownBenignAction = reminder))
                assertEquals(Block.PROFILE, block(sameProfile = false, knownBenignAction = reminder))
                assertEquals(Block.UNAVAILABLE, block(intent = false, knownBenignAction = reminder))
            }
            assertFalse(known(pkg, "Delete"))
            assertFalse(known(pkg, "Dismiss all"))
            assertFalse(known(pkg, "Open"))
        }
        assertFalse(known("example.other", "Snooze"))
        assertFalse(known("example.other", "Dismiss"))
    }

    @Test fun softwareUpdateReminderIsNarrowAndRetainsIndependentGuards() {
        fun known(pkg: String, title: String, broadcast: Boolean = true, service: Boolean = false) =
            FloatingActionPolicy.knownBenignAction(pkg, false, title, true, service, broadcast)
        for (pkg in listOf("com.wssyncmldm", "com.sec.android.soagent")) {
            for (title in listOf("Remind me in 24 hrs", " Remind me in 24 hours ")) {
                assertTrue(FloatingActionPolicy.softwareUpdateReminder(pkg, title))
                assertTrue(known(pkg, title))
                assertTrue(known(pkg, title, broadcast = false, service = true))
                assertFalse(known(pkg, title, broadcast = false))
                assertNull(block(knownBenignAction = known(pkg, title)))
                assertEquals(Block.SYSTEM, block(auth = true, knownBenignAction = true))
                assertEquals(Block.SYSTEM, block(reply = true, knownBenignAction = true))
                assertEquals(Block.SYSTEM, block(creator = false, knownBenignAction = true))
                assertEquals(Block.SYSTEM, block(background = false, knownBenignAction = true))
                assertEquals(Block.PROFILE, block(sameProfile = false, knownBenignAction = true))
                assertEquals(Block.UNAVAILABLE, block(intent = false, knownBenignAction = true))
                assertTrue(FloatingActionPolicy.useNativeUnlock(false, true,
                    FloatingActionPolicy.softwareUpdateReminder(pkg, title)))
                assertFalse(FloatingActionPolicy.useNativeUnlock(false, false,
                    FloatingActionPolicy.softwareUpdateReminder(pkg, title)))
            }
            for (title in listOf("Install", "Update now", "Disable updates", "Remind me later")) {
                assertFalse(known(pkg, title))
                assertFalse(FloatingActionPolicy.softwareUpdateReminder(pkg, title))
            }
        }
        assertFalse(known("example.other", "Remind me in 24 hrs"))
    }

    @Test fun samsungHealthReminderActionsUseOriginalBackgroundOrNativeAuthentication() {
        val pkg = "com.sec.android.app.shealth"
        for (label in listOf("Take", " TAKE ", "Snooze", "snooze", "Skip", " SKIP ")) {
            val handoff = FloatingActionPolicy.samsungHealthReminderHandoff(pkg, label)
            assertTrue(handoff)
            assertTrue(FloatingActionPolicy.useNativeUnlock(false, true, handoff))
            assertFalse(FloatingActionPolicy.useNativeUnlock(false, false, handoff))
            assertFalse(FloatingActionPolicy.samsungHealthReminderHandoff("example.other", label))
            val broadcast = FloatingActionPolicy.knownBenignAction(pkg, false, label, false, false, true)
            val service = FloatingActionPolicy.knownBenignAction(pkg, false, label, false, true, false)
            assertTrue(broadcast)
            assertTrue(service)
            assertFalse(FloatingActionPolicy.knownBenignAction(pkg, false, label, false, false, false))
            assertFalse(FloatingActionPolicy.knownBenignAction("example.other", false, label, false, true, true))
            assertNull(block(knownBenignAction = broadcast))
            assertEquals(Block.SYSTEM, block(auth = true, knownBenignAction = broadcast))
            assertEquals(Block.SYSTEM, block(reply = true, knownBenignAction = broadcast))
            assertEquals(Block.SYSTEM, block(creator = false, knownBenignAction = broadcast))
            assertEquals(Block.SYSTEM, block(background = false, knownBenignAction = broadcast))
            assertEquals(Block.PROFILE, block(sameProfile = false, knownBenignAction = broadcast))
            assertEquals(Block.UNAVAILABLE, block(intent = false, knownBenignAction = broadcast))
        }
        for (label in listOf("Take all", "Snooze all", "Skip all", "Open", "Dismiss", "")) {
            assertFalse(FloatingActionPolicy.samsungHealthReminderHandoff(pkg, label))
            assertFalse(FloatingActionPolicy.knownBenignAction(pkg, false, label, false, true, true))
        }
    }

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

    @Test fun knownActionStillRequiresAllIndependentGuards() {
        assertNull(block(knownBenignAction = true))
        assertEquals(Block.PROFILE, block(sameProfile = false, knownBenignAction = true))
        assertEquals(Block.SYSTEM, block(auth = true, knownBenignAction = true))
        assertEquals(Block.SYSTEM, block(reply = true, knownBenignAction = true))
        assertEquals(Block.SYSTEM, block(creator = false, knownBenignAction = true))
        assertEquals(Block.SYSTEM, block(background = false, knownBenignAction = true))
        assertEquals(Block.UNAVAILABLE, block(intent = false, knownBenignAction = true))
    }

    @Test fun classificationIsLimitedToKnownAppAuthoredActions() {
        fun known(pkg: String, read: Boolean = false, title: String = "Exit",
            ongoing: Boolean = true, service: Boolean = true) =
            FloatingActionPolicy.knownBenignAction(pkg, read, title, ongoing, service)
        assertTrue(known("com.termux"))
        assertFalse(known("com.termux", title = "Run"))
        assertFalse(known("com.termux", ongoing = false))
        assertFalse(known("com.termux", service = false))
        assertTrue(known("com.whatsapp", read = true))
        assertFalse(known("com.whatsapp", title = "Mark as read"))
        assertTrue(known("example.other", read = true))
        assertFalse(known("example.other"))
    }

    @Test fun gmailReadLabelWithoutSemanticHintUsesExistingReadPolicy() {
        fun known(pkg: String, title: String) =
            FloatingActionPolicy.knownBenignAction(pkg, false, title, false, false)
        val gmailRead = known("com.google.android.gm", "Mark as read")
        assertTrue(gmailRead)
        assertTrue(known("com.google.android.gm", "MARK AS READ"))
        assertFalse(known("com.google.android.gm", "Delete"))
        assertFalse(known("com.google.android.gm", "Mark as unread"))
        assertFalse(known("example.other", "Mark as read"))
        assertNull(block(knownBenignAction = gmailRead))
        assertEquals(Block.SYSTEM, block(auth = true, knownBenignAction = gmailRead))
        assertEquals(Block.SYSTEM, block(reply = true, knownBenignAction = gmailRead))
        assertEquals(Block.SYSTEM, block(background = false, knownBenignAction = gmailRead))
        assertEquals(Block.SYSTEM, block(creator = false, knownBenignAction = gmailRead))
        assertEquals(Block.PROFILE, block(sameProfile = false, knownBenignAction = gmailRead))
        assertEquals(Block.UNAVAILABLE, block(intent = false, knownBenignAction = gmailRead))
    }

    @Test fun clearSmsDeleteOnlyMatchesExactAppActionAndBroadcast() {
        fun known(pkg: String = "app.clearsms", title: String = "Delete",
            broadcast: Boolean = true) =
            FloatingActionPolicy.knownBenignAction(pkg, false, title, false, false, broadcast)
        val delete = known()
        assertTrue(delete)
        assertTrue(known(title = "DELETE"))
        assertFalse(known(pkg = "com.google.android.gm"))
        assertFalse(known(pkg = "example.other"))
        assertFalse(known(title = "Delete all"))
        assertFalse(known(title = "Block"))
        assertFalse(known(broadcast = false))
        assertNull(block(knownBenignAction = delete))
        assertEquals(Block.SYSTEM, block(auth = true, knownBenignAction = delete))
        assertEquals(Block.SYSTEM, block(reply = true, knownBenignAction = delete))
        assertEquals(Block.SYSTEM, block(background = false, knownBenignAction = delete))
        assertEquals(Block.SYSTEM, block(creator = false, knownBenignAction = delete))
        assertEquals(Block.PROFILE, block(sameProfile = false, knownBenignAction = delete))
        assertEquals(Block.UNAVAILABLE, block(intent = false, knownBenignAction = delete))
    }

    @Test fun whatsAppReplyComposerRequiresActualTextActionAndIndependentGuards() {
        fun eligible(pkg: String = "com.whatsapp", text: Boolean = true,
            noData: Boolean = true, mutable: Boolean = true, background: Boolean = true,
            sameProfile: Boolean = true, sameCreator: Boolean = true) =
            FloatingActionPolicy.whatsAppReplyCandidate(pkg, text, noData,
                mutable, background, sameProfile, sameCreator)
        assertTrue(eligible())
        assertFalse(eligible(pkg = "example.other"))
        assertFalse(eligible(text = false))
        assertFalse(eligible(noData = false))
        assertFalse(eligible(mutable = false))
        assertFalse(eligible(background = false))
        assertFalse(eligible(sameProfile = false))
        assertFalse(eligible(sameCreator = false))
        // This is not an exception to the plain locked-action policy.
        assertEquals(Block.SYSTEM, block(reply = true, knownBenignAction = true))
    }

    @Test fun exhaustivePolicyMatrixPreservesAllIndependentGuards() {
        for (mask in 0 until 512) {
            fun bit(n: Int) = mask and (1 shl n) != 0
            val decision = block(bit(0), bit(1), bit(2), bit(3), bit(4), bit(5), bit(6), bit(7), bit(8))
            val allowed = bit(0) && !bit(1) && !bit(2) && bit(3) &&
                bit(4) && bit(5) && (bit(6) || !bit(7) || bit(8))
            assertEquals("Combination $mask", allowed, decision == null)
        }
    }
}
