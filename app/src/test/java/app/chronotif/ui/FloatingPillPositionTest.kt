package app.chronotif.ui

import org.junit.Assert.*
import org.junit.Test

class FloatingPillPositionTest {
    private val ids = listOf("ap:media", "c:first", "h:running", "c:running")
    @Test fun allFourPositionCombinationsPreserveCardOrder() {
        for (mediaBelow in listOf(false, true)) for (iconsBelow in listOf(false, true)) {
            val separate = FloatingCardAppearance.separateIconPill(true, mediaBelow, iconsBelow)
            val actual = FloatingCardAppearance.positionedPills(ids, mediaBelow, iconsBelow, separate)
            assertEquals(ids.drop(1), actual.filter { it != "ap:media" && it != "pile:icons" })
            assertEquals(mediaBelow, actual.indexOf("ap:media") > actual.indexOf("c:running"))
            assertEquals(separate, "pile:icons" in actual)
            if (separate) assertEquals(iconsBelow,
                actual.indexOf("pile:icons") > actual.indexOf("c:running"))
        }
    }

    @Test fun lowerIconsCanExistWithoutMedia() {
        val cards = ids.drop(1)
        assertFalse(FloatingCardAppearance.separateIconPill(false, false, false))
        assertTrue(FloatingCardAppearance.separateIconPill(false, false, true))
        assertEquals(cards + "pile:icons",
            FloatingCardAppearance.positionedPills(cards, false, true, true))
    }
}
