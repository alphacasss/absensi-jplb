package id.jplb.absensi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BootReceiverAutoStartTest {
    @Test
    fun validInputs_returnsCoordinate() {
        assertEquals(-8.6236389 to 116.1491389,
            autoStartTarget(true, true, "-8.6236389", "116.1491389"))
    }

    @Test
    fun devModeOff_noStart() {
        assertNull(autoStartTarget(false, true, "-8.0", "116.0"))
    }

    @Test
    fun toggleOff_noStart() {
        assertNull(autoStartTarget(true, false, "-8.0", "116.0"))
    }

    @Test
    fun blankCoordinates_noStart() {
        assertNull(autoStartTarget(true, true, null, "116.0"))
        assertNull(autoStartTarget(true, true, "abc", "116.0"))
    }

    @Test
    fun outOfRangeCoordinates_noStart() {
        assertNull(autoStartTarget(true, true, "-91.0", "116.0"))
        assertNull(autoStartTarget(true, true, "-8.0", "999.0"))
    }
}
