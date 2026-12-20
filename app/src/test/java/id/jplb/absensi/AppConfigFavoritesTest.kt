package id.jplb.absensi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppConfigFavoritesTest {
    @Test
    fun gudangConstants_matchDmsCoordinate() {
        assertEquals(-8.6236389, AppConfig.GUDANG_FAV_LAT, 1e-7)
        assertEquals(116.1491389, AppConfig.GUDANG_FAV_LNG, 1e-7)
        assertEquals("Gudang Bengkel", AppConfig.GUDANG_FAV_NAME)
    }

    @Test
    fun seedFavorites_freshInstall_addsBothFavoritesAndAppliesLegacyDefaults() {
        val (json, applyLegacy) = AppConfig.seedFavorites("[]", 0)
        assertTrue(applyLegacy)
        assertTrue(json.contains("Lokasi Default"))
        assertTrue(json.contains("Gudang Bengkel"))
    }

    @Test
    fun seedFavorites_upgradeFromV1_addsGudangWithoutLegacyDefaults() {
        val existing = """[{"name":"Lokasi Default","lat":-8.6,"lng":116.4}]"""
        val (json, applyLegacy) = AppConfig.seedFavorites(existing, 1)
        assertFalse(applyLegacy)
        assertTrue(json.contains("Gudang Bengkel"))
        assertTrue(json.contains("-8.6"))
    }

    @Test
    fun seedFavorites_existingGudang_notDuplicated() {
        val existing = """[{"name":"Gudang Bengkel","lat":1.0,"lng":2.0}]"""
        val (json, _) = AppConfig.seedFavorites(existing, 1)
        assertEquals(1, json.split("Gudang Bengkel").size - 1)
    }

    @Test
    fun seedFavorites_malformedJson_startsFresh() {
        val (json, _) = AppConfig.seedFavorites("not json", 1)
        assertTrue(json.contains("Gudang Bengkel"))
        assertTrue(org.json.JSONArray(json).length() >= 1)
    }

    @Test
    fun withFavorite_preservesOtherFavorites() {
        val json = AppConfig.withFavorite("[]", "A", 1.0, 2.0)
        val result = AppConfig.withFavorite(json, "B", 3.0, 4.0)
        val arr = org.json.JSONArray(result)
        assertEquals(2, arr.length())
    }
}
