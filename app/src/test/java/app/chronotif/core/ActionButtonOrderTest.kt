// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.core

import org.junit.Assert.*
import org.junit.Test

class ActionButtonOrderTest {
    @Test fun firstReadMovesToRightWithoutChangingOtherIndices() =
        assertEquals(listOf(1, 2, 0), ActionButtonOrder.indices(3, 0))
    @Test fun middleReadMovesToRight() =
        assertEquals(listOf(0, 2, 1), ActionButtonOrder.indices(3, 1))
    @Test fun alreadyRightStaysRight() =
        assertEquals(listOf(0, 1, 2), ActionButtonOrder.indices(3, 2))
    @Test fun readOutsideThreeVisibleButtonsIsIncluded() =
        assertEquals(listOf(0, 1, 4), ActionButtonOrder.indices(5, 4))
    @Test fun noReadPreservesOriginalOrderAndLimit() =
        assertEquals(listOf(0, 1, 2), ActionButtonOrder.indices(5, -1))
    @Test fun singleReadKeepsOriginalIndex() =
        assertEquals(listOf(0), ActionButtonOrder.indices(1, 0))
    @Test fun noActionsHasNoIndices() =
        assertTrue(ActionButtonOrder.indices(0, -1).isEmpty())
    @Test fun recognizesReadLabelsForDisplayOnly() {
        assertTrue(ActionButtonOrder.readLabel(" MARK AS READ "))
        assertTrue(ActionButtonOrder.readLabel("تحديد كمقروء"))
        assertFalse(ActionButtonOrder.readLabel("Mark as unread"))
        assertFalse(ActionButtonOrder.readLabel("Reply"))
        assertFalse(ActionButtonOrder.readLabel(null))
    }
}
