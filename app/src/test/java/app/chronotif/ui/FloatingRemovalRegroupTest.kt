package app.chronotif.ui

import org.junit.Assert.*
import org.junit.Test

class FloatingRemovalRegroupTest {
    @Test fun groupClearNeverCreditsTransientReplacementRows() {
        assertTrue(FloatingRemovalRegroup.allowsReplacementCredit(true, false))
        assertFalse(FloatingRemovalRegroup.allowsReplacementCredit(true, true))
        assertFalse(FloatingRemovalRegroup.allowsReplacementCredit(false, false))
        assertFalse(FloatingRemovalRegroup.allowsReplacementCredit(false, true))
    }

    @Test fun ordinaryRemovalKeepsOriginalAnchorOrder() {
        assertEquals(emptyMap<String?, List<String>>(),
            FloatingRemovalRegroup.replacementBlocks(listOf("upper", "swipe", "lower"),
                listOf("upper", "lower")))
    }

    @Test fun groupBecomingSingletonConsumesOnlyItsOldSlot() {
        assertEquals(mapOf("lower" to listOf("singleton")),
            FloatingRemovalRegroup.replacementBlocks(listOf("upper", "swipe", "group", "lower"),
                listOf("upper", "singleton", "lower")))
        assertEquals(listOf(20, 80), FloatingRemovalRegroup.remainingGap(listOf(120, 80), 100))
        assertEquals(listOf(0, 40), FloatingRemovalRegroup.remainingGap(listOf(80, 60), 100))
    }

    @Test fun replacementBlocksUseTheirOwnLowerAnchor() {
        assertEquals(mapOf("middle" to listOf("newGroup"), null to listOf("newTail")),
            FloatingRemovalRegroup.replacementBlocks(listOf("oldGroup", "middle", "oldTail"),
                listOf("newGroup", "middle", "newTail")))
    }

    @Test fun actualOrderChangeUsesGeometryFallback() {
        assertNull(FloatingRemovalRegroup.replacementBlocks(listOf("upper", "swipe", "lower"),
            listOf("lower", "upper")))
    }

    @Test fun noNegativeOrDoubleCountedGap() {
        assertEquals(listOf(0, 0), FloatingRemovalRegroup.remainingGap(listOf(30, 50), 120))
        assertEquals(listOf(30, 50), FloatingRemovalRegroup.remainingGap(listOf(30, 50), 0))
    }
}
