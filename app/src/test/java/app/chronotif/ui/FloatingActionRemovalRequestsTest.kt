package app.chronotif.ui

import org.junit.Assert.*
import org.junit.Test

class FloatingActionRemovalRequestsTest {
    @Test fun sentActionAloneDoesNotAnimateRemoval() {
        val requests = FloatingActionRemovalRequests()
        requests.record("a", 100L)
        assertTrue(requests.confirmed(200L) { false }.isEmpty())
        assertEquals(setOf("a"), requests.confirmed(300L) { it == "a" })
        assertTrue(requests.confirmed(400L) { true }.isEmpty())
    }

    @Test fun failedOrExpiredActionCannotTriggerAnimation() {
        val requests = FloatingActionRemovalRequests()
        requests.record("failed", 100L)
        requests.forget("failed")
        requests.record("expired", 100L)
        assertTrue(requests.confirmed(2101L) { true }.isEmpty())
    }

    @Test fun onlyConfirmedKeysAreConsumed() {
        val requests = FloatingActionRemovalRequests()
        requests.record("a", 0L)
        requests.record("b", 0L)
        assertEquals(setOf("a"), requests.confirmed(100L) { it == "a" })
        assertEquals(setOf("b"), requests.confirmed(200L) { true })
        requests.record("c", 300L)
        requests.clear()
        assertTrue(requests.confirmed(400L) { true }.isEmpty())
    }

    @Test fun contentFreeSurfaceContractsAndFadesTogether() {
        assertEquals(1f, FloatingActionRemovalRequests.surfaceFraction(100, 100), .001f)
        assertEquals(.5f, FloatingActionRemovalRequests.surfaceFraction(50, 100), .001f)
        assertEquals(0f, FloatingActionRemovalRequests.surfaceFraction(0, 100), .001f)
        assertEquals(1f, FloatingActionRemovalRequests.surfaceFraction(120, 100), .001f)
        assertEquals(0f, FloatingActionRemovalRequests.surfaceFraction(50, 0), .001f)
    }
}
