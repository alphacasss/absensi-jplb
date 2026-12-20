package id.jplb.absensi

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/** Verifikasi APK OTA: sertifikat penandatangan harus sama dengan aplikasi terpasang. */
object ApkVerifier {

    fun fingerprint(cert: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(cert)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun sameSigner(installed: List<String>, downloaded: List<String>): Boolean =
        downloaded.isNotEmpty() && installed.any { it in downloaded }

    /** Cocokkan hash SHA-256 dengan digest GitHub; null berarti tidak tersedia. */
    fun matchesDigest(expected: String?, actualHex: String): Boolean {
        val value = expected?.removePrefix("sha256:")?.trim() ?: return true
        return value.equals(actualHex, ignoreCase = true)
    }

    fun flags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }

    fun signatures(info: PackageInfo): List<String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return info.signingInfo?.signingCertificateHistory
                ?.map { fingerprint(it.toByteArray()) }
                ?: emptyList()
        }
        @Suppress("DEPRECATION")
        return info.signatures?.map { fingerprint(it.toByteArray()) } ?: emptyList()
    }
}
