// SPDX-License-Identifier: GPL-3.0-or-later
package app.chronotif.core

import org.junit.Assert.*
import org.junit.Test

class FloatingChargingDismissalsTest {
    @Test fun onlyOrdinaryChargingStatusQualifies() {
        fun matches(title: String, text: String, kind: Kind = Kind.RUNNING) =
            FloatingChargingDismissals.isChargingInfo(kind, title, text)
        assertTrue(matches("Charging", "25% (57 m until full)"))
        assertTrue(matches("Charging", "26% (1 h 2 m until full)"))
        assertTrue(matches("Charging", "100%"))
        assertFalse(matches("Charging", "Battery overheating"))
        assertFalse(matches("Charging", "25% (disconnect charger)"))
        assertFalse(matches("Low battery", "25%"))
        assertFalse(matches("Termux", "25%"))
        assertFalse(matches("Charging", "25%", Kind.NOTIFICATION))
        assertFalse(matches("Charging", "25%", Kind.MEDIA))
    }

    @Test fun hiddenForOnlyThisNotificationLifetime() {
        val hidden = FloatingChargingDismissals()
        assertFalse(hidden.hide("other", false))
        assertTrue(hidden.hide("charging", true))
        hidden.onPosted("charging", true)
        assertTrue(hidden.isHidden("charging", true))
        assertFalse(hidden.isHidden("other", true))
        assertFalse(hidden.isHidden("charging", false))
        hidden.onPosted("charging", false)
        assertFalse(hidden.isHidden("charging", true))
        hidden.hide("charging", true)
        hidden.remove("charging")
        assertFalse(hidden.isHidden("charging", true))
        hidden.hide("charging", true)
        hidden.clear()
        assertFalse(hidden.isHidden("charging", true))
    }
}
