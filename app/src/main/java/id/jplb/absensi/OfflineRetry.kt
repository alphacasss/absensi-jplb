package id.jplb.absensi

/** Keputusan tampilan banner offline dan retry otomatis saat koneksi kembali. */
object OfflineRetry {

    fun shouldShowBanner(isOnline: Boolean): Boolean = !isOnline

    fun shouldAutoRetry(isOnline: Boolean, wasOffline: Boolean): Boolean =
        isOnline && wasOffline
}
