package app.chronotif.ui

import org.junit.Assert.*
import org.junit.Test

class LockTriggerGeometryTest {
    @Test fun defaultZoneIsCenteredAndLeavesFingerprintAreaFree() {
        val r = LockTriggerGeometry.calculate(1080, 2340, 36, null, 50, 60, 46, 36)!!
        assertEquals(540, r.x + r.width / 2)
        assertTrue(r.y >= 936)
        assertTrue(r.y + r.height <= 1638)
        assertTrue(r.height >= 600)
    }
    @Test fun fittedSensorClipsTheZone() {
        val r = LockTriggerGeometry.calculate(1080, 2340, 36, .64f, 50, 72, 46, 36)!!
        assertTrue(r.y + r.height < (2340 * .64f).toInt())
    }
    @Test fun noRoomMeansNoOverlay() {
        assertNull(LockTriggerGeometry.calculate(1080, 2340, 36, .41f, 50, 60, 46, 36))
    }
}
