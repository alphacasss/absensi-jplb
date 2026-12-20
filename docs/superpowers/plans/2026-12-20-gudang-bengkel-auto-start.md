# Gudang Bengkel, Auto-on Dev Mode & Auto-start Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Tambah favorit "Gudang Bengkel", aktifkan mode pengembang internal otomatis saat aplikasi dibuka, tampilkan panduan Developer Options, dan nyalakan lokasi virtual otomatis setelah boot.

**Architecture:** Favorit dan flag disimpan di SharedPreferences `absensi_jplb`. Logika migrasi/keputusan diekstrak jadi fungsi murni di `AppConfig` dan `BootReceiver` agar bisa diuji di JVM tanpa Robolectric. `BootReceiver` memanggil `MockLocationService.ACTION_START` dengan koordinat terakhir yang tersimpan.

**Tech Stack:** Kotlin, Android SDK (minSdk 21 / targetSdk 34 / compileSdk 36), Jetpack Material 1.12.0, JUnit 4.13.2, Gradle Kotlin DSL.

**Spec:** `docs/superpowers/specs/2026-12-20-gudang-bengkel-auto-start-design.md`

## Global Constraints
- Java 17, Kotlin `jvmTarget = "17"`,compileSdk 36, build-tools 36.0.0, minSdk 21, targetSdk 34.
- `versionCode = 11` → `12`, `versionName = "1.2.8"` → `"1.2.9"`.
- Paket `id.jplb.absensi`; SharedPreferences name `absensi_jplb`; kunci `map_favorites`, `mock_lat`, `mock_lng`, `dev_mode`, `mock_defaults_version`.
- Semua teks UI baru berbahasa Indonesia, mengikuti gaya `strings.xml` yang ada.
- Jangan ubah URL, otorisasi, Chrome Custom Tabs, WebView, atau mekanisme approve admin.
- Koordinat Gudang Bengkel: `lat = -8.6236389`, `lng = 116.1491389` (dari `8°37'25.1"S 116°08'56.9"E`).

## Review Focus
1. Install lama (versi 1) dengan `mock_lat`/`mock_lng` custom → harus tetap terpakai, tidak di-reset ke default; diuji Task 1 lewat `applyLegacyDefaults = false`.
2. Migrasi dijalankan dua kali → favorit "Gudang Bengkel" tidak dobel; diuji Task 1.
3. User sudah mematikan mode pengembang (flag ada, stored `false`) → harus tetap mati; diuji Task 2.
4. Auto-start dinyalakan tapi koordinat belum ada / tidak valid → service tidak boleh jalan; diuji Task 4.
5. JSON favorit korup → migrasi harus tetap menghasilkan array valid berisi Gudang Bengkel; diuji Task 1.

---

### Task 1: Favorit Gudang Bengkel + migrasi aman

**Files:**
- Modify: `app/src/main/java/id/jplb/absensi/AppConfig.kt:11-51`
- Create: `app/src/test/java/id/jplb/absensi/AppConfigFavoritesTest.kt`

**Interfaces:**
- Consumes: `AppConfig.DEFAULT_FAV_NAME`, `DEFAULT_MOCK_LAT`, `DEFAULT_MOCK_LNG` (sudah ada).
- Produces: `AppConfig.GUDANG_FAV_NAME`, `GUDANG_FAV_LAT`, `GUDANG_FAV_LNG`; `AppConfig.withFavorite(favoritesJson: String, name: String, lat: Double, lng: Double): String`; `AppConfig.seedFavorites(favoritesJson: String, version: Int): Pair<String, Boolean>`; `AppConfig.ensureMockDefaults(context: Context)` dengan gate `mock_defaults_version = 2`.

- [ ] **Step 1: Tulis test yang gagal** di `app/src/test/java/id/jplb/absensi/AppConfigFavoritesTest.kt`

```kotlin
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
```

- [ ] **Step 2: Jalankan test, pastikan gagal**

Run: `./gradlew.bat testDebugUnitTest --tests "id.jplb.absensi.AppConfigFavoritesTest"`
Expected: FAIL — `GUDANG_FAV_NAME` / `seedFavorites` belum ada.

- [ ] **Step 3: Implementasi di `AppConfig.kt`**

Tambah konstanta `GUDANG_FAV_NAME = "Gudang Bengkel"`, `GUDANG_FAV_LAT = -8.6236389`, `GUDANG_FAV_LNG = 116.1491389`.

Tambah fungsi murni:
- `withFavorite(favoritesJson: String, name: String, lat: Double, lng: Double): String` — parse `JSONArray`; jika ada objek dengan `name` sama, kembalikan string array apa adanya; jika tidak, append `JSONObject` berisi `name`, `lat`, `lng`; kondisi `catch` mengembalikan array baru berisi entri tersebut.
- `seedFavorites(favoritesJson: String, version: Int): Pair<String, Boolean>` — `version == 0`: `withFavorite` untuk `DEFAULT_FAV_NAME` lalu `GUDANG_FAV_NAME`, return `Pair(json, true)`; `version == 1`: `withFavorite` untuk `GUDANG_FAV_NAME` saja, return `Pair(json, false)`; `version >= 2`: `Pair(favoritesJson, false)`.

Ubah `ensureMockDefaults`: baca `version`, return lebih awal jika `>= 2`, baca `map_favorites` (default `"[]"`), panggil `seedFavorites`, simpan hasil JSON, tulis `mock_lat`/`mock_lng` hanya jika `applyLegacy = true`, lalu `putInt("mock_defaults_version", 2)`.

- [ ] **Step 4: Jalankan test, pastikan lulus**

Run: `./gradlew.bat testDebugUnitTest --tests "id.jplb.absensi.AppConfigFavoritesTest"`
Expected: PASS (6 test).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/id/jplb/absensi/AppConfig.kt app/src/test/java/id/jplb/absensi/AppConfigFavoritesTest.kt
git commit -m "feat: seed Gudang Bengkel favorite with safe migration"
```

---

### Task 2: Mode pengembang internal aktif otomatis

**Files:**
- Modify: `app/src/main/java/id/jplb/absensi/AppConfig.kt`
- Modify: `app/src/main/java/id/jplb/absensi/MainActivity.kt:72-80`
- Create: `app/src/test/java/id/jplb/absensi/AppConfigDevModeTest.kt`

**Interfaces:**
- Consumes: SharedPreferences `absensi_jplb`, kunci `dev_mode`, `dev_mode_auto_on`.
- Produces: `AppConfig.resolveDevMode(hasAutoOnFlag: Boolean, stored: Boolean): Boolean`; `AppConfig.ensureDevModeDefault(context: Context)`.

- [ ] **Step 1: Tulis test yang gagal**

```kotlin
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
```

- [ ] **Step 2: Jalankan test, pastikan gagal**

Run: `./gradlew.bat testDebugUnitTest --tests "id.jplb.absensi.AppConfigDevModeTest"`
Expected: FAIL — `resolveDevMode` belum ada.

- [ ] **Step 3: Implementasi**

Di `AppConfig.kt`:
- `resolveDevMode(hasAutoOnFlag: Boolean, stored: Boolean): Boolean` → `if (!hasAutoOnFlag) true else stored`.
- `ensureDevModeDefault(context: Context)`: baca prefs; jika belum punya `dev_mode_auto_on`, tulis `dev_mode = true` dan `dev_mode_auto_on = true`.

Di `MainActivity.kt` `onCreate()`: panggil `AppConfig.ensureDevModeDefault(this)` sebelum `applyDevMode()`. Ubah default `getBoolean("dev_mode", false)` → `getBoolean("dev_mode", true)` baik di `applyDevMode()` maupun di handler long-press; handler tetap toggle (`!prefs.getBoolean("dev_mode", true)`) agar user bisa mematikan.

- [ ] **Step 4: Jalankan test, pastikan lulus**

Run: `./gradlew.bat testDebugUnitTest --tests "id.jplb.absensi.AppConfigDevModeTest"`
Expected: PASS (3 test).

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/id/jplb/absensi/AppConfig.kt app/src/main/java/id/jplb/absensi/MainActivity.kt app/src/test/java/id/jplb/absensi/AppConfigDevModeTest.kt
git commit -m "feat: enable internal dev mode on first launch"
```

---

### Task 3: Panduan Developer Options di layar Lokasi Virtual

**Files:**
- Modify: `app/src/main/res/values/strings.xml:42`
- Modify: `app/src/main/res/layout/activity_mock.xml:29-46`

**Interfaces:**
- Consumes: tidak ada.
- Produces: `R.string.mock_dev_guide_title`, `R.string.mock_dev_guide`; kartu panduan di atas kartu peringatan existing.

- [ ] **Step 1: Tambah string**

Di `strings.xml`, perbarui `mock_instruction` agar menyebut panduan, dan tambah:

```xml
<string name="mock_dev_guide_title">Panduan tiap HP (lakukan sekali)</string>
<string name="mock_dev_guide">1. Buka Pengaturan → Tentang ponsel → ketuk \'Nomor build\' / \'Build number\' 7 kali.\n2. Kembali ke Pengaturan → Opsi pengembang / Developer options.\n3. Pilih \'Aplikasi lokasi tiruan\' / \'Select mock location app\' → pilih Absensi Gudang JPLB.\n4. Buka aplikasi ini → tekan \'Aktifkan Lokasi\'.\nNama menu bisa beda tiap merek HP. Tanpa langkah 3, lokasi virtual ditolak Android.</string>
```

- [ ] **Step 2: Tambah kartu di layout**

Di `activity_mock.xml`, sisipkan `MaterialCardView` sebelum kartu peringatan, berisi `TextView` dengan `android:text="@string/mock_dev_guide_title"` (bold, 15sp) dan `TextView` `@string/mock_dev_guide` (13sp, `textColor="@color/text_dim"`, `lineSpacingExtra="3dp"`), gaya kartu sama dengan kartu existing (`cardBackgroundColor="@color/surface"`, `cardCornerRadius="16dp"`, `strokeColor="@color/stroke"`).

- [ ] **Step 3: Verifikasi build**

Run: `./gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL — resource terkompilasi, tidak ada `resource not found`.

- [ ] **Step 4: Commit**

```bash
git add app/src/main/res/values/strings.xml app/src/main/res/layout/activity_mock.xml
git commit -m "docs: add per-phone developer options guide"
```

---

### Task 4: Auto-start lokasi virtual saat boot + toggle

**Files:**
- Create: `app/src/main/java/id/jplb/absensi/BootReceiver.kt`
- Create: `app/src/test/java/id/jplb/absensi/BootReceiverAutoStartTest.kt`
- Modify: `app/src/main/AndroidManifest.xml:14,80-83`
- Modify: `app/src/main/res/layout/activity_mock.xml`
- Modify: `app/src/main/res/values/strings.xml`
- Modify: `app/src/main/java/id/jplb/absensi/MockLocationActivity.kt:63-77`

**Interfaces:**
- Consumes: `MockLocationService.ACTION_START`, `EXTRA_LAT`, `EXTRA_LNG`; pref `dev_mode`, `mock_lat`, `mock_lng`, `mock_auto_start`.
- Produces: `internal fun autoStartTarget(devMode: Boolean, autoStart: Boolean, latRaw: String?, lngRaw: String?): Pair<Double, Double>?`; `BootReceiver`; `R.id.swAutoStart`; pref `mock_auto_start` default `true`.

- [ ] **Step 1: Tulis test yang gagal**

```kotlin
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
```

- [ ] **Step 2: Jalankan test, pastikan gagal**

Run: `./gradlew.bat testDebugUnitTest --tests "id.jplb.absensi.BootReceiverAutoStartTest"`
Expected: FAIL — `autoStartTarget` belum ada.

- [ ] **Step 3: Implementasi `BootReceiver.kt`**

Tambah `internal fun autoStartTarget(devMode: Boolean, autoStart: Boolean, latRaw: String?, lngRaw: String?): Pair<Double, Double>?`: return `null` jika `!devMode`, `!autoStart`, atau parsed lat/lng `null` / di luar rentang `-90..90` / `-180..180`; selain itu return `lat to lng`.

Tambah `class BootReceiver : BroadcastReceiver()`: baca prefs `absensi_jplb`; `dev_mode` default `true`, `mock_auto_start` default `true`; panggil `autoStartTarget`; jika tidak null, buat `Intent(context, MockLocationService::class.java)` dengan `action = ACTION_START`, `putExtra(EXTRA_LAT/LNG)`, lalu `ContextCompat.startForegroundService` di dalam `try/catch` (abaikan exception agar tidak crash saat Android melarang FGS dari background).

- [ ] **Step 4: Daftarkan receiver di manifest**

Tambah `<uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />` setelah permission `REQUEST_INSTALL_PACKAGES`. Di dalam `<application>`, tambah receiver `.BootReceiver` dengan `android:enabled="true"` dan `android:exported="false"`, intent-filter untuk `android.intent.action.BOOT_COMPLETED` dan `android.intent.action.MY_PACKAGE_REPLACED`.

- [ ] **Step 5: Tambah toggle di UI**

Tambah string `mock_auto_start` = `"Aktif otomatis saat HP dinyalakan"`. Di `activity_mock.xml`, sisipkan `com.google.android.material.materialswitch.MaterialSwitch` dengan `android:id="@+id/swAutoStart"` setelah kartu panduan, `android:checked="true"`, `android:text="@string/mock_auto_start"`. Di `MockLocationActivity.onCreate()`, inisialisasi `swAutoStart.isChecked = prefs.getBoolean("mock_auto_start", true)` dan `setOnCheckedChangeListener` menyimpan ke pref `mock_auto_start`.

- [ ] **Step 6: Jalankan test, pastikan lulus**

Run: `./gradlew.bat testDebugUnitTest --tests "id.jplb.absensi.BootReceiverAutoStartTest"`
Expected: PASS (5 test).

- [ ] **Step 7: Commit**

```bash
git add app/src/main/java/id/jplb/absensi/BootReceiver.kt app/src/test/java/id/jplb/absensi/BootReceiverAutoStartTest.kt app/src/main/AndroidManifest.xml app/src/main/res/layout/activity_mock.xml app/src/main/res/values/strings.xml app/src/main/java/id/jplb/absensi/MockLocationActivity.kt
git commit -m "feat: auto-start mock location after boot with toggle"
```

---

### Task 5: Bump versi, README, verifikasi akhir

**Files:**
- Modify: `app/build.gradle.kts:26-27`
- Modify: `README.md:35-50`

**Interfaces:**
- Consumes: semua task sebelumnya.
- Produces: APK debug final; dokumentasi fitur baru.

- [ ] **Step 1: Bump versi**

Di `app/build.gradle.kts`: `versionCode = 12`, `versionName = "1.2.9"`.

- [ ] **Step 2: Update README**

Tambah di bagian "Lokasi Virtual": favorit baru "Gudang Bengkel" (`-8.6236389, 116.1491389`); mode pengembang internal aktif otomatis saat aplikasi dibuka (long-press teks versi untuk mematikan); panduan Developer Options tiap HP; toggle auto-start saat HP dinyalakan + catatan butuh izin lokasi & app terpilih sbg mock location app.

- [ ] **Step 3: Jalankan semua unit test**

Run: `./gradlew.bat testDebugUnitTest`
Expected: PASS (semua test, termasuk `ApkVerifierTest` dan `OfflineRetryTest` yang sudah ada).

- [ ] **Step 4: Build debug**

Run: `./gradlew.bat assembleDebug`
Expected: BUILD SUCCESSFUL; APK di `app/build/outputs/apk/debug/app-debug.apk`.

- [ ] **Step 5: Commit**

```bash
git add app/build.gradle.kts README.md
git commit -m "chore: bump version to 1.2.9 and document new features"
```
