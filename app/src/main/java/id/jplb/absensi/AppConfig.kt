package id.jplb.absensi

import android.content.Context
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

object AppConfig {
    const val DEFAULT_URL =
        "https://script.google.com/macros/s/AKfycbwRz_d-BelbTHUAe_195XoNvUr6YoN4TWMt5f9YJp9I8BHM0Z0frb0ydmSsbvDSeKWF/exec"
    private const val PREF_NAME = "absensi_jplb"
    const val PREF_URL = "app_url"

    /** Kunci lama dipertahankan agar ID dari versi sebelumnya tidak hilang. */
    const val PREF_DEVICE_ID = "device_id"
    private const val LEGACY_DEVICE_ID_KEY = "jplb_device_id"
    private const val PREF_DEVICE_OVERRIDE = "device_id_override"

    const val DEFAULT_MOCK_LAT = -8.633967
    const val DEFAULT_MOCK_LNG = 116.440739
    const val DEFAULT_FAV_NAME = "Lokasi Default"
    const val WORKSHOP_FAV_NAME = "Gudang Bengkel"
    const val WORKSHOP_MOCK_LAT = -8.6236389
    const val WORKSHOP_MOCK_LNG = 116.1491389
    private const val MOCK_DEFAULTS_VERSION = 3

    fun getUrl(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.getString(PREF_URL, DEFAULT_URL) ?: DEFAULT_URL
    }

    /** Migrasi: pasang koordinat default dan favorit bawaan (termasuk Gudang Bengkel). */
    fun ensureMockDefaults(context: Context) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val version = prefs.getInt("mock_defaults_version", 0)
        if (version >= MOCK_DEFAULTS_VERSION) return

        val favorites = try {
            JSONArray(prefs.getString("map_favorites", "[]"))
        } catch (e: Exception) {
            JSONArray()
        }

        if (version < 1 && indexOfFavorite(favorites, DEFAULT_FAV_NAME) < 0) {
            favorites.put(
                JSONObject()
                    .put("name", DEFAULT_FAV_NAME)
                    .put("lat", DEFAULT_MOCK_LAT)
                    .put("lng", DEFAULT_MOCK_LNG)
            )
        }
        if (version < 3) {
            val idx = indexOfFavorite(favorites, WORKSHOP_FAV_NAME)
            if (idx < 0) {
                favorites.put(
                    JSONObject()
                        .put("name", WORKSHOP_FAV_NAME)
                        .put("lat", WORKSHOP_MOCK_LAT)
                        .put("lng", WORKSHOP_MOCK_LNG)
                )
            } else {
                // Perbarui ke koordinat terbaru yang lebih presisi.
                try {
                    val item = favorites.getJSONObject(idx)
                    if (item.optDouble("lat") != WORKSHOP_MOCK_LAT ||
                        item.optDouble("lng") != WORKSHOP_MOCK_LNG
                    ) {
                        item.put("lat", WORKSHOP_MOCK_LAT)
                        item.put("lng", WORKSHOP_MOCK_LNG)
                        favorites.put(idx, item)
                    }
                } catch (_: Exception) {
                }
            }
        }

        val editor = prefs.edit()
            .putString("map_favorites", favorites.toString())
            .putInt("mock_defaults_version", MOCK_DEFAULTS_VERSION)
        if (version < 1) {
            editor.putString("mock_lat", DEFAULT_MOCK_LAT.toString())
                .putString("mock_lng", DEFAULT_MOCK_LNG.toString())
        }
        editor.apply()
    }

    fun defaultFavorites(): JSONArray = JSONArray()
        .put(
            JSONObject()
                .put("name", DEFAULT_FAV_NAME)
                .put("lat", DEFAULT_MOCK_LAT)
                .put("lng", DEFAULT_MOCK_LNG)
        )
        .put(
            JSONObject()
                .put("name", WORKSHOP_FAV_NAME)
                .put("lat", WORKSHOP_MOCK_LAT)
                .put("lng", WORKSHOP_MOCK_LNG)
        )

    private fun indexOfFavorite(favorites: JSONArray, name: String): Int {
        for (i in 0 until favorites.length()) {
            try {
                if (favorites.getJSONObject(i).optString("name") == name) return i
            } catch (_: Exception) {
            }
        }
        return -1
    }

    /** Generate/ensure device ID (UUID, stored once). */
    fun ensureDeviceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        var deviceId = prefs.getString(PREF_DEVICE_ID, null)
        if (deviceId.isNullOrBlank()) {
            deviceId = prefs.getString(LEGACY_DEVICE_ID_KEY, null)
        }
        if (deviceId.isNullOrBlank()) {
            deviceId = UUID.randomUUID().toString()
        }
        if (prefs.getString(PREF_DEVICE_ID, null) != deviceId) {
            prefs.edit().putString(PREF_DEVICE_ID, deviceId).apply()
        }
        return deviceId
    }

    /** Format JSON sama seperti v1.2.10 agar saling kompatibel. */
    fun exportDeviceIdJson(context: Context): String {
        return org.json.JSONObject()
            .put("device_id", ensureDeviceId(context))
            .put("app", "id.jplb.absensi")
            .put("version", BuildConfig.VERSION_NAME)
            .toString()
    }

    /** Terima JSON ({ "device_id": "..." }) atau teks polos berisi ID. */
    fun importDeviceIdJson(context: Context, raw: String): Boolean {
        val text = raw.trim()
        if (text.isEmpty()) return false
        val deviceId = try {
            if (text.startsWith("{")) {
                org.json.JSONObject(text).optString("device_id", "").trim()
            } else {
                text
            }
        } catch (e: Exception) {
            ""
        }
        if (deviceId.isEmpty() || deviceId.contains('\n')) return false
        setDeviceId(context, deviceId)
        return true
    }

    /** Simpan ID yang dipakai halaman absensi (localStorage Chrome/WebView). */
    fun setDeviceId(context: Context, deviceId: String) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putString(PREF_DEVICE_ID, deviceId)
            .putBoolean(PREF_DEVICE_OVERRIDE, true)
            .apply()
    }

    /** True jika pengguna sudah mengimpor ID dari perangkat lain. */
    fun hasDeviceOverride(context: Context): Boolean {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(PREF_DEVICE_OVERRIDE, false)
    }

    fun saveUrl(context: Context, url: String?) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        if (url == null) prefs.edit().remove(PREF_URL).apply()
        else prefs.edit().putString(PREF_URL, url).apply()
    }
}