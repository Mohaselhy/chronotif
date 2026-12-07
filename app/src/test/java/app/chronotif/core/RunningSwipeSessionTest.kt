// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.core

import org.junit.Assert.*
import org.junit.Test

class RunningSwipeSessionTest {
    @Test fun localHideIsSpecificToNotificationInstance() {
        val session = RunningSwipeSession()
        session.hide("running", 100L)
        assertTrue(session.isHidden("running", 100L))
        assertFalse(session.isHidden("running", 101L))
        assertFalse(session.isHidden("other", 100L))
        session.clear()
        assertFalse(session.isHidden("running", 100L))
    }

    @Test fun onlyOrdinaryRunningNotificationsQualify() {
        fun eligible(modern: Boolean = true, running: Boolean = true, ongoing: Boolean = true,
                     protected: Boolean = false, app: Boolean = true, category: Boolean = true,
                     fullScreen: Boolean = false) =
            RunningSwipeSession.eligible(modern, running, ongoing, protected, app, category, fullScreen)
        assertTrue(eligible())
        assertFalse(eligible(modern = false))
        assertFalse(eligible(running = false))
        assertFalse(eligible(ongoing = false))
        assertFalse(eligible(protected = true))
        assertFalse(eligible(app = false))
        assertFalse(eligible(category = false))
        assertFalse(eligible(fullScreen = true))
    }
}
