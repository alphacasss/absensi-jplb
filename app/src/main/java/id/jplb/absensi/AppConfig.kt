package id.jplb.absensi

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object AppConfig {
    const val DEFAULT_URL =
        "https://script.google.com/macros/s/AKfycbwRz_d-BelbTHUAe_195XoNvUr6YoN4TWMt5f9YJp9I8BHM0Z0frb0ydmSsbvDSeKWF/exec"
    private const val PREF_NAME = "absensi_jplb"
    const val PREF_URL = "app_url"
    const val PREF_DEVICE_ID = "device_id"

    const val DEFAULT_MOCK_LAT = -8.633967
    const val DEFAULT_MOCK_LNG = 116.440739
    const val DEFAULT_FAV_NAME = "Lokasi Default"

    const val GUDANG_FAV_NAME = "Gudang Bengkel"
    const val GUDANG_FAV_LAT = -8.6236389
    const val GUDANG_FAV_LNG = 116.1491389

    fun getUrl(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.getString(PREF_URL, DEFAULT_URL) ?: DEFAULT_URL
    }

    /** Tambah entri favorit hanya jika nama belum ada. Murni, bisa diuji di JVM. */
    fun withFavorite(favoritesJson: String, name: String, lat: Double, lng: Double): String {
        val favorites = try {
            JSONArray(favoritesJson)
        } catch (e: Exception) {
            JSONArray()
        }
        for (i in 0 until favorites.length()) {
            val item = try {
                favorites.getJSONObject(i)
            } catch (e: Exception) {
                continue
            }
            if (item.optString("name") == name) return favorites.toString()
        }
        favorites.put(
            JSONObject()
                .put("name", name)
                .put("lat", lat)
                .put("lng", lng)
        )
        return favorites.toString()
    }

    /**
     * Hasil migrasi favorit. Boolean kedua = apakah koordinat default lama perlu dipasang.
     * Install lama (v1) tidak boleh menimpa koordinat yang sudah dipilih user.
     */
    fun seedFavorites(favoritesJson: String, version: Int): Pair<String, Boolean> {
        if (version >= 2) return favoritesJson to false
        if (version == 0) {
            var json = withFavorite(favoritesJson, DEFAULT_FAV_NAME, DEFAULT_MOCK_LAT, DEFAULT_MOCK_LNG)
            json = withFavorite(json, GUDANG_FAV_NAME, GUDANG_FAV_LAT, GUDANG_FAV_LNG)
            return json to true
        }
        return withFavorite(favoritesJson, GUDANG_FAV_NAME, GUDANG_FAV_LAT, GUDANG_FAV_LNG) to false
    }

    /** Migrasi sekali: pasang koordinat default dan favorit bawaan. */
    fun ensureMockDefaults(context: Context) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val version = prefs.getInt("mock_defaults_version", 0)
        if (version >= 2) return

        val raw = try {
            prefs.getString("map_favorites", "[]") ?: "[]"
        } catch (e: Exception) {
            "[]"
        }
        val (favorites, applyLegacyDefaults) = seedFavorites(raw, version)
        val editor = prefs.edit()
            .putString("map_favorites", favorites)
            .putInt("mock_defaults_version", 2)
        if (applyLegacyDefaults) {
            editor.putString("mock_lat", DEFAULT_MOCK_LAT.toString())
            editor.putString("mock_lng", DEFAULT_MOCK_LNG.toString())
        }
        editor.apply()
    }

    /** Flag belum ada = install baru/upgrade: mode pengembang internal menyala. */
    fun resolveDevMode(hasAutoOnFlag: Boolean, stored: Boolean): Boolean =
        if (!hasAutoOnFlag) true else stored

    fun ensureDevModeDefault(context: Context) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        if (prefs.contains("dev_mode_auto_on")) return
        val enabled = resolveDevMode(false, prefs.getBoolean("dev_mode", false))
        prefs.edit()
            .putBoolean("dev_mode", enabled)
            .putBoolean("dev_mode_auto_on", true)
            .apply()
    }

    fun saveUrl(context: Context, url: String?) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        if (url == null) prefs.edit().remove(PREF_URL).apply()
        else prefs.edit().putString(PREF_URL, url).apply()
    }

    /** ID perangkat aplikasi (bukan localStorage Chrome). Dihasilkan sekali, dipakai ulang. */
    fun getDeviceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return prefs.getString(PREF_DEVICE_ID, "")?.takeIf { it.isNotBlank() }
            ?: run {
                val id = java.util.UUID.randomUUID().toString()
                prefs.edit().putString(PREF_DEVICE_ID, id).apply()
                id
            }
    }

    /** Ekspor device ID ke JSON string. */
    fun exportDeviceIdJson(context: Context): String {
        val id = getDeviceId(context)
        return org.json.JSONObject()
            .put("device_id", id)
            .put("app", "id.jplb.absensi")
            .put("version", BuildConfig.VERSION_NAME)
            .toString()
    }

    /** Impor device ID dari JSON string. Kembalikan true jika berhasil. */
    fun importDeviceIdJson(context: Context, json: String): Boolean {
        return try {
            val obj = org.json.JSONObject(json)
            val id = obj.optString("device_id", null)
            if (id.isNullOrBlank()) false
            else {
                prefsEdit(context).putString(PREF_DEVICE_ID, id).apply()
                true
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun prefsEdit(context: Context) =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
}
