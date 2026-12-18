package app.chronotif.ui

import org.junit.Assert.*
import org.junit.Test

class FloatingSubstackDismissalsTest {
    @Test fun multipleMembersRemainHiddenUntilTheirHandoffFinishes() {
        val p = FloatingSubstackDismissals<Any>()
        val a = Any()
        val b = Any()
        val ticket = Any()
        p.track("a", a, ticket)
        p.track("b", b, ticket)
        assertTrue(p.hides("a", a))
        assertTrue(p.hides("b", b))
        assertFalse(p.hides("c", Any()))
        assertTrue(p.finish(ticket))
        assertFalse(p.hides("a", a))
        assertFalse(p.hides("b", b))
    }

    @Test fun aReplacementNotificationNeverInheritsTheDismissal() {
        val p = FloatingSubstackDismissals<Any>()
        val old = Any()
        val fresh = Any()
        p.track("same", old, Any())
        assertFalse(p.hides("same", fresh))
        assertFalse(p.hides("same", old))
    }

    @Test fun olderHandoffCannotReleaseNewerRequest() {
        val p = FloatingSubstackDismissals<Any>()
        val entry = Any()
        val old = Any()
        val current = Any()
        p.track("a", entry, old)
        p.track("a", entry, current)
        assertFalse(p.finish(old))
        assertTrue(p.hides("a", entry))
        assertTrue(p.finish(current))
        assertFalse(p.hides("a", entry))
    }
}
