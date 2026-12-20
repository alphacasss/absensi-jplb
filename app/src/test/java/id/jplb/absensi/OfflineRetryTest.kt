package id.jplb.absensi

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineRetryTest {

    @Test
    fun shouldShowBanner_onlyWhenOffline() {
        assertTrue(OfflineRetry.shouldShowBanner(false))
        assertFalse(OfflineRetry.shouldShowBanner(true))
    }

    @Test
    fun shouldAutoRetry_whenConnectionReturnsAfterOffline() {
        assertTrue(OfflineRetry.shouldAutoRetry(isOnline = true, wasOffline = true))
    }

    @Test
    fun shouldAutoRetry_skipsWhenNeverOfflineOrStillOffline() {
        assertFalse(OfflineRetry.shouldAutoRetry(isOnline = true, wasOffline = false))
        assertFalse(OfflineRetry.shouldAutoRetry(isOnline = false, wasOffline = true))
    }
}
