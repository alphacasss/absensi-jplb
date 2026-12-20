package id.jplb.absensi

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppConfigDevModeTest {
    @Test
    fun freshInstall_devModeOn() {
        assertTrue(AppConfig.resolveDevMode(false, false))
    }

    @Test
    fun flagPresent_storedTrue_staysOn() {
        assertTrue(AppConfig.resolveDevMode(true, true))
    }

    @Test
    fun userDisabled_staysOff() {
        assertFalse(AppConfig.resolveDevMode(true, false))
    }
}
