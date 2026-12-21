package id.jplb.absensi

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Deteksi dan upaya otomatis mengaktifkan izin "mock location".
 *
 * Android membatasi perubahan Opsi Pengembang / pilihan mock location app hanya
 * untuk aplikasi sistem, shell (ADB), atau root. Aplikasi ini mencoba jalur
 * otomatis yang tersedia (root / WRITE_SECURE_SETTINGS), lalu jika tidak bisa
 * activity akan mengarahkan pengguna ke layar pengaturan yang tepat.
 */
object MockPermissionHelper {
    private const val OP_MOCK_LOCATION = "android:mock_location"

    fun isDeveloperOptionsEnabled(context: Context): Boolean {
        return try {
            Settings.Global.getInt(
                context.contentResolver,
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
                0
            ) != 0
        } catch (_: Exception) {
            false
        }
    }

    fun isMockLocationAllowed(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
                val mode = appOps.checkOpNoThrow(
                    OP_MOCK_LOCATION,
                    Process.myUid(),
                    context.packageName
                )
                mode == AppOpsManager.MODE_ALLOWED
            } else {
                Settings.Secure.getInt(context.contentResolver, "mock_location", 0) == 1
            }
        } catch (_: Exception) {
            false
        }
    }

    /** Coba aktifkan tanpa interaksi pengguna. Panggil dari background thread. */
    fun tryAutoEnable(context: Context): Boolean {
        if (isMockLocationAllowed(context)) return true

        // 1) Perangkat root: aktifkan Opsi Pengembang + pilih aplikasi ini.
        tryRootEnable(context)
        if (isMockLocationAllowed(context)) return true

        // 2) WRITE_SECURE_SETTINGS (bisa diberikan lewat ADB: pm grant ...).
        tryWriteSecureSettings(context)
        return isMockLocationAllowed(context)
    }

    private fun tryRootEnable(context: Context) {
        val pkg = context.packageName
        val cmd = "settings put global development_settings_enabled 1; " +
            "settings put secure mock_location 1; " +
            "appops set $pkg $OP_MOCK_LOCATION allow"
        try {
            val process = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(true)
                .start()
            try {
                process.inputStream.bufferedReader().use { it.readText() }
            } catch (_: Exception) {
            }
            process.waitFor()
        } catch (_: Exception) {
            // Tidak ada root / su ditolak.
        }
    }

    private fun tryWriteSecureSettings(context: Context) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_SECURE_SETTINGS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return
        try {
            Settings.Global.putInt(
                context.contentResolver,
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
                1
            )
            @Suppress("DEPRECATION")
            Settings.Secure.putInt(context.contentResolver, "mock_location", 1)
        } catch (_: Exception) {
        }
    }
}
