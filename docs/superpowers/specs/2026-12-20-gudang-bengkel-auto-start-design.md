# Design: Favorit "Gudang Bengkel" + Panduan Dev Mode & Auto-start

Tanggal: 2026-12-20

## Intent
Update `absensi-jplb`:
1. Tambah titik favorit **Gudang Bengkel** dari koordinat DMS `8°37'25.1"S 116°08'56.9"E`.
2. Tambah panduan mengaktifkan Developer Options di tiap HP + auto-start lokasi virtual saat HP dinyalakan. User memilih **Keduanya**.
3. Mode pengembang **internal** langsung aktif saat aplikasi dibuka. Alasan user: kebanyakan orang tidak paham cara long-press teks versi.

## Goals
- Favorit "Gudang Bengkel" muncul di pemilih peta, baik install baru maupun lama setelah update.
- Tombol "Atur Lokasi Virtual" langsung terlihat saat aplikasi dibuka — tanpa long-press.
- Panduan singkat & jelas di layar Lokasi Virtual: aktifkan Developer Options (ketuk *Build number* 7×) lalu pilih aplikasi ini sbg *mock location app*.
- Lokasi virtual menyala otomatis setelah boot; bisa dimatikan lewat toggle.

## Non-goals
- Tidak mengaktifkan Developer Options **sistem** secara programmatic. Mustahil tanpa root/ADB — izin `WRITE_SECURE_SETTINGS` hanya untuk shell/system. Tetap jadi panduan, bukan otomatis.
- Tidak mengubah URL, otorisasi, Chrome Custom Tabs, WebView.

## Constraints
- Favorit = JSON `map_favorites` di SharedPreferences `absensi_jplb`; seed via `AppConfig.ensureMockDefaults()`, gate `mock_defaults_version`.
- Dev mode internal = pref `dev_mode` di `MainActivity`; saat ini default `false`, di-toggle long-press teks versi.
- Koordinat terakhir tersimpan sbg `mock_lat`/`mock_lng` di `doStart()`.
- Android 12+ membatasi foreground service dari background; boot start dibungkus try/catch.

## Approaches
1. Hardcode favorit di UI — ditolak: tidak persist, hilang saat reinstall/clear data.
2. Seed via migrasi `ensureMockDefaults()` — **dipilih**: jalan di install baru & lama, aman via gate versi.
3. Biarkan long-press — ditolak: user bilang kebanyakan orang tidak paham. **Dipilih:** default `dev_mode = true` + migrasi sekali untuk install lama; long-press tetap bisa dipakai untuk mematikan.
4. Panduan sbg string + kartu di `activity_mock.xml`; auto-start via `BootReceiver` + pref toggle — **dipilih**.

## Design (keputusan)
1. `AppConfig.kt`: konversi DMS → desimal `lat = -8.6236389`, `lng = 116.1491389`. Tambah konstanta `GUDANG_FAV_NAME`, `GUDANG_FAV_LAT`, `GUDANG_FAV_LNG`. Gate `mock_defaults_version` 1 → 2. Migrasi v2: tambah favorit "Gudang Bengkel" jika belum ada; **jangan** timpa `mock_lat`/`mock_lng` milik user.
2. `AppConfig.ensureDevModeDefault(context)`: jika flag `dev_mode_auto_on` belum ada → set `dev_mode = true` + flag `true`. Panggil di `MainActivity.onCreate()` sebelum `applyDevMode()`. Ini mengaktifkan tombol mock di install baru **dan** lama. Default `getBoolean("dev_mode", true)`; long-press tetap toggle (bisa matikan).
3. `strings.xml`: perbarui `mock_instruction`; tambah `mock_dev_guide_title`, `mock_dev_guide`, `mock_auto_start`. Teks panduan pakai bahasa sederhana: "Pengaturan → Tentang ponsel → ketuk Nomor build 7 kali → Pengaturan → Opsi pengembang → Aplikasi lokasi tiruan → pilih Absensi Gudang JPLB". Catatan: nama menu beda tiap merek HP.
4. `activity_mock.xml`: kartu "Panduan tiap HP" berisi langkah bernomor di bagian atas + `SwitchMaterial` "Aktif otomatis saat HP dinyalakan" (default on) di atas tombol aktifkan.
5. `MockLocationActivity.kt`: ikat switch ke pref `mock_auto_start` (default `true`).
6. `AndroidManifest.xml`: izin `RECEIVE_BOOT_COMPLETED` + receiver `.BootReceiver` (`BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`).
7. `BootReceiver.kt` (baru): jika `dev_mode` && `mock_auto_start` && `mock_lat`/`mock_lng` valid → start `MockLocationService` `ACTION_START` (try/catch agar tidak crash).
8. `app/build.gradle.kts`: `versionCode` 11 → 12, `versionName` `1.2.8` → `1.2.9`. OTA butuh release GitHub baru; tidak saya publish.
9. `README.md`: catat favorit baru, auto-on mode internal, panduan dev mode, auto-start.

## Build & verifikasi
`./gradlew.bat assembleDebug`, cek `app/build/outputs/apk/debug/app-debug.apk`. Estimasi ~5-8 menit.
