package id.jplb.absensi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/** Parse koordinat tersimpan. Null berarti tidak ada koordinat valid — jangan pernah pakai (0,0). */
internal fun parseCoordinates(latRaw: String?, lngRaw: String?): Pair<Double, Double>? {
    val lat = latRaw?.trim()?.toDoubleOrNull() ?: return null
    val lng = lngRaw?.trim()?.toDoubleOrNull() ?: return null
    if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
    return lat to lng
}

/** Keputusan murni: kapan auto-start boleh jalan. */
internal fun autoStartTarget(
    devMode: Boolean,
    autoStart: Boolean,
    latRaw: String?,
    lngRaw: String?
): Pair<Double, Double>? {
    if (!devMode || !autoStart) return null
    return parseCoordinates(latRaw, lngRaw)
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = context.getSharedPreferences("absensi_jplb", Context.MODE_PRIVATE)
        val target = autoStartTarget(
            devMode = prefs.getBoolean("dev_mode", true),
            autoStart = prefs.getBoolean("mock_auto_start", true),
            latRaw = prefs.getString("mock_lat", null),
            lngRaw = prefs.getString("mock_lng", null)
        ) ?: return

        val serviceIntent = Intent(context, MockLocationService::class.java).apply {
            action = MockLocationService.ACTION_START
            putExtra(MockLocationService.EXTRA_LAT, target.first)
            putExtra(MockLocationService.EXTRA_LNG, target.second)
        }
        try {
            ContextCompat.startForegroundService(context, serviceIntent)
        } catch (e: Exception) {
            // Android 12+ bisa melarang foreground service dari background saat boot.
        }
    }
}
