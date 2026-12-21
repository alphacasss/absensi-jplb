package id.jplb.absensi

import android.Manifest
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import org.json.JSONArray

class MockLocationActivity : AppCompatActivity() {

    companion object {
        private const val PREF_PENDING_ACTIVE = "pending_mock_active"
        private const val PREF_PENDING_LAT = "pending_mock_lat"
        private const val PREF_PENDING_LNG = "pending_mock_lng"
    }

    private lateinit var etLat: EditText
    private lateinit var etLng: EditText
    private lateinit var tvStatus: TextView
    private lateinit var tvPermission: TextView
    private lateinit var favContainer: LinearLayout
    private val prefs by lazy { getSharedPreferences("absensi_jplb", Context.MODE_PRIVATE) }

    private var pendingStart: Pair<Double, Double>? = null
    private var manualFlow = false
    private var openedAboutPhone = false
    private var openedDevSettings = false
    private var checkingPermission = false
    private var setupDialogShowing = false
    private var manualDialogShowing = false
    private var resumeDialogShowing = false
    private var activeDialog: AlertDialog? = null
    private var receiverRegistered = false

    private val mockStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateStatus()
        }
    }

    private val requestLocation = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        // result bisa kosong bila dialog dibatalkan; jangan anggap sukses.
        val granted = result.isNotEmpty() && result.values.all { it }
        if (granted) {
            ensureNotificationPermission()
            pendingStart?.let { (lat, lng) ->
                pendingStart = null
                doStart(lat, lng)
            }
        } else {
            pendingStart = null
            val message = if (result.isNotEmpty()) {
                "Pilih \"While using the app\" / \"Saat aplikasi digunakan\" dan aktifkan \"Use precise location\" / \"Gunakan lokasi presisi\" agar lokasi virtual bisa aktif"
            } else {
                "Izin lokasi diperlukan untuk mengaktifkan lokasi virtual"
            }
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }

    private val requestNotifications = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val pickLocation = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val data = result.data ?: return@registerForActivityResult
            etLat.setText(data.getDoubleExtra("lat", 0.0).toString())
            etLng.setText(data.getDoubleExtra("lng", 0.0).toString())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppConfig.ensureMockDefaults(this)
        setContentView(R.layout.activity_mock)

        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }
        etLat = findViewById(R.id.etLat)
        etLng = findViewById(R.id.etLng)
        tvStatus = findViewById(R.id.tvMockStatus)
        tvPermission = findViewById(R.id.tvMockPermission)
        favContainer = findViewById(R.id.favContainerMock)

        etLat.setText(prefs.getString("mock_lat", AppConfig.DEFAULT_MOCK_LAT.toString()))
        etLng.setText(prefs.getString("mock_lng", AppConfig.DEFAULT_MOCK_LNG.toString()))

        findViewById<View>(R.id.btnPickMap).setOnClickListener {
            val intent = Intent(this, MapPickerActivity::class.java).apply {
                putExtra("lat", etLat.text.toString().toDoubleOrNull() ?: AppConfig.DEFAULT_MOCK_LAT)
                putExtra("lng", etLng.text.toString().toDoubleOrNull() ?: AppConfig.DEFAULT_MOCK_LNG)
            }
            pickLocation.launch(intent)
        }
        findViewById<View>(R.id.btnStartMock).setOnClickListener { startMock() }
        findViewById<View>(R.id.btnStopMock).setOnClickListener { stopMock() }
        renderFavorites()
        updateStatus()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(
                this,
                mockStateReceiver,
                IntentFilter(MockLocationService.ACTION_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
        renderFavorites()
        updateStatus()
        resumePendingFlow()
    }

    override fun onPause() {
        super.onPause()
        if (receiverRegistered) {
            try {
                unregisterReceiver(mockStateReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
    }

    /**
     * Melanjutkan alur izin lokasi virtual yang tertunda.
     *
     * Alur otomatis (auto-klik):
     *  - Bila layanan aksesibilitas aktif, Pengaturan dibuka dan layanan mengklik
     *    Opsi Pengembang -> Select mock location app -> aplikasi ini, lalu kembali ke sini.
     *  - Bila belum aktif, pengguna dipandu mengaktifkannya sekali.
     *  - Bila memilih manual, panduan langkah demi langkah ditampilkan.
     */
    private fun resumePendingFlow() {
        if (!prefs.getBoolean(PREF_PENDING_ACTIVE, false)) {
            if (prefs.getBoolean(MockAutoClickService.PREF_FLOW_ACTIVE, false) &&
                !MockAutoClickService.isEnabled(this)
            ) {
                prefs.edit().putBoolean(MockAutoClickService.PREF_FLOW_ACTIVE, false).apply()
            }
            return
        }

        val lat = prefs.getString(PREF_PENDING_LAT, null)?.toDoubleOrNull()
        val lng = prefs.getString(PREF_PENDING_LNG, null)?.toDoubleOrNull()
        if (lat == null || lng == null) {
            cancelPendingFlow()
            return
        }

        val allowed = MockPermissionHelper.isMockLocationAllowed(this)
        val flowActive = prefs.getBoolean(MockAutoClickService.PREF_FLOW_ACTIVE, false)
        val autoEnabled = MockAutoClickService.isEnabled(this)
        val flowResult = prefs.getString(MockAutoClickService.PREF_FLOW_RESULT, null)

        if (allowed) {
            prefs.edit()
                .putBoolean(PREF_PENDING_ACTIVE, false)
                .putBoolean(MockAutoClickService.PREF_FLOW_ACTIVE, false)
                .remove(MockAutoClickService.PREF_FLOW_RESULT)
                .apply()
            manualFlow = false
            openedAboutPhone = false
            openedDevSettings = false
            setupDialogShowing = false
            manualDialogShowing = false
            resumeDialogShowing = false
            activeDialog?.dismiss()
            activeDialog = null
            Toast.makeText(this, "Izin lokasi virtual aktif", Toast.LENGTH_SHORT).show()
            if (!MockLocationService.isRunning) doStart(lat, lng)
            return
        }

        if (flowResult != null) {
            prefs.edit().remove(MockAutoClickService.PREF_FLOW_RESULT).apply()
            if (flowResult == MockAutoClickService.RESULT_FAILED) {
                manualFlow = true
                guideManualPermission()
                return
            }
        }

        if (manualFlow) {
            if (openedAboutPhone || openedDevSettings) {
                openedAboutPhone = false
                openedDevSettings = false
                guideManualPermission()
            }
            return
        }

        val autoConnected = autoEnabled && MockAutoClickService.isConnected()
        if (flowActive && autoConnected) {
            // Pengguna kembali ke aplikasi saat auto-klik masih berjalan (mis. menekan Back).
            if (!resumeDialogShowing) {
                resumeDialogShowing = true
                activeDialog = AlertDialog.Builder(this)
                    .setTitle("Auto-Klik Terhenti")
                    .setMessage(
                        "Anda kembali ke aplikasi sebelum proses di Pengaturan selesai.\n\n" +
                            "Lanjutkan auto-klik atau batalkan?"
                    )
                    .setPositiveButton("Lanjutkan") { _, _ ->
                        resumeDialogShowing = false
                        launchAutoFlowSettings(resetTimeout = true)
                    }
                    .setNegativeButton("Batalkan") { _, _ ->
                        resumeDialogShowing = false
                        cancelPendingFlow()
                    }
                    .setOnCancelListener { resumeDialogShowing = false }
                    .show()
            }
            return
        }

        if (autoConnected && !flowActive) {
            // Layanan aksesibilitas baru saja diaktifkan; langsung mulai auto-klik.
            startAutoFlow()
            return
        }

        if (autoEnabled && !autoConnected) {
            // Layanan belum terhubung (mis. baru diaktifkan ulang); coba mulai ulang alur.
            startAutoFlow()
            return
        }

        if (!autoEnabled) {
            if (!setupDialogShowing) guideEnableAutoClick()
            return
        }
    }

    private fun updateStatus() {
        tvStatus.setText(if (MockLocationService.isRunning) R.string.mock_status_on else R.string.mock_status_off)
        val allowed = MockPermissionHelper.isMockLocationAllowed(this)
        val autoLabel = if (MockAutoClickService.isEnabled(this)) "aktif" else "nonaktif"
        tvPermission.text = when {
            allowed -> "Izin lokasi virtual: AKTIF\nAuto-klik: $autoLabel"
            !MockPermissionHelper.isDeveloperOptionsEnabled(this) ->
                "Izin lokasi virtual: belum aktif (Opsi Pengembang belum dinyalakan)\nAuto-klik: $autoLabel"
            else ->
                "Izin lokasi virtual: belum aktif (pilih aplikasi ini di Opsi Pengembang)\nAuto-klik: $autoLabel"
        }
    }

    private fun loadFavorites(): JSONArray {
        val raw = prefs.getString("map_favorites", null) ?: return AppConfig.defaultFavorites()
        return try {
            JSONArray(raw)
        } catch (e: Exception) {
            JSONArray()
        }
    }

    private fun renderFavorites() {
        favContainer.removeAllViews()
        val favorites = loadFavorites()
        for (i in 0 until favorites.length()) {
            val item = favorites.getJSONObject(i)
            val name = item.optString("name", "Lokasi ${i + 1}")
            val button = MaterialButton(this).apply {
                text = name
                isSingleLine = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = 12 }
                setOnClickListener {
                    etLat.setText(item.optDouble("lat").toString())
                    etLng.setText(item.optDouble("lng").toString())
                    Toast.makeText(
                        this@MockLocationActivity,
                        "Favorit: $name",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                setOnLongClickListener {
                    AlertDialog.Builder(this@MockLocationActivity)
                        .setTitle(name)
                        .setMessage("Hapus lokasi favorit ini?")
                        .setPositiveButton("Hapus") { _, _ ->
                            val current = loadFavorites()
                            if (i in 0 until current.length()) {
                                current.remove(i)
                                prefs.edit().putString("map_favorites", current.toString()).apply()
                                renderFavorites()
                            }
                        }
                        .setNegativeButton("Batal", null)
                        .show()
                    true
                }
            }
            favContainer.addView(button)
        }
    }

    private fun hasLocationPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun startMock() {
        val lat = etLat.text.toString().trim().toDoubleOrNull()
        val lng = etLng.text.toString().trim().toDoubleOrNull()
        if (lat == null || lng == null || lat !in -90.0..90.0 || lng !in -180.0..180.0) {
            Toast.makeText(this, "Latitude -90..90, longitude -180..180", Toast.LENGTH_LONG).show()
            return
        }
        if (!hasLocationPermission()) {
            pendingStart = lat to lng
            requestLocation.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
            return
        }
        ensureNotificationPermission()
        doStart(lat, lng)
    }

    private fun doStart(lat: Double, lng: Double) {
        if (checkingPermission) return
        prefs.edit().putString("mock_lat", lat.toString()).putString("mock_lng", lng.toString()).apply()

        if (MockPermissionHelper.isMockLocationAllowed(this)) {
            startMockService(lat, lng)
            return
        }

        // Coba aktifkan otomatis lewat root / izin istimewa di background thread.
        checkingPermission = true
        Thread {
            val ok = MockPermissionHelper.tryAutoEnable(applicationContext)
            runOnUiThread {
                checkingPermission = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (ok) {
                    startMockService(lat, lng)
                } else {
                    beginPermissionFlow(lat, lng)
                }
            }
        }.start()
    }

    private fun beginPermissionFlow(lat: Double, lng: Double) {
        prefs.edit()
            .putBoolean(PREF_PENDING_ACTIVE, true)
            .putString(PREF_PENDING_LAT, lat.toString())
            .putString(PREF_PENDING_LNG, lng.toString())
            .apply()
        manualFlow = false
        openedAboutPhone = false
        openedDevSettings = false
        if (MockAutoClickService.isEnabled(this)) {
            startAutoFlow()
        } else {
            guideEnableAutoClick()
        }
    }

    private fun startAutoFlow() {
        MockAutoClickService.startFlow(this)
        Toast.makeText(this, "Mengarahkan ke Pengaturan… auto-klik berjalan", Toast.LENGTH_LONG).show()
        launchAutoFlowSettings(resetTimeout = false)
    }

    private fun launchAutoFlowSettings(resetTimeout: Boolean) {
        if (resetTimeout) {
            prefs.edit()
                .putLong(MockAutoClickService.PREF_FLOW_STARTED_AT, System.currentTimeMillis())
                .apply()
        }
        if (MockPermissionHelper.isDeveloperOptionsEnabled(this)) {
            openDeveloperSettings()
        } else {
            openAboutPhoneSettings()
        }
    }

    private fun startMockService(lat: Double, lng: Double) {
        val intent = Intent(this, MockLocationService::class.java).apply {
            action = MockLocationService.ACTION_START
            putExtra(MockLocationService.EXTRA_LAT, lat)
            putExtra(MockLocationService.EXTRA_LNG, lng)
        }
        try {
            ContextCompat.startForegroundService(this, intent)
            tvStatus.setText(R.string.mock_status_on)
            updateStatus()
        } catch (e: Exception) {
            Toast.makeText(this, "Gagal mengaktifkan: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Panduan sekali-aktifkan agar aplikasi boleh mengklik Pengaturan secara otomatis.
     */
    private fun guideEnableAutoClick() {
        setupDialogShowing = true
        activeDialog = AlertDialog.Builder(this)
            .setTitle("Aktifkan Auto-Klik (sekali saja)")
            .setMessage(
                "Agar aplikasi bisa menyalakan Opsi Pengembang dan memilih aplikasi ini secara otomatis, " +
                    "nyalakan layanan aksesibilitas \"${getString(R.string.auto_click_label)}\" satu kali.\n\n" +
                    "Langkah:\n" +
                    "1. Ketuk \"Buka Aksesibilitas\".\n" +
                    "2. Pilih \"Installed apps\" / \"Aplikasi terpasang\" / \"Aplikasi yang diunduh\" → " +
                    "\"${getString(R.string.app_name)}\" → nyalakan \"${getString(R.string.auto_click_label)}\".\n" +
                    "   • Xiaomi/Redmi: Pengaturan tambahan → Aksesibilitas → Aplikasi yang diunduh.\n" +
                    "   • Vivo: Pintasan & aksesibilitas → Aksesibilitas.\n" +
                    "   • OPPO/realme: Pengaturan tambahan → Aksesibilitas.\n" +
                    "   • Infinix: Sistem → Aksesibilitas (atau Aksesibilitas).\n" +
                    "3. Jika muncul peringatan, tunggu hitungan selesai lalu ketuk Izinkan/Allow.\n" +
                    "4. Jika muncul \"Restricted setting\" / \"Pembatasan pengaturan\": ketuk \"Info Aplikasi\", " +
                    "buka menu ⋮ di kanan atas → \"Allow restricted settings\" / " +
                    "\"Izinkan pengaturan yang dibatasi\", lalu ulangi langkah 2.\n" +
                    "5. Kembali ke aplikasi ini — Opsi Pengembang akan diaktifkan dan aplikasi ini dipilih otomatis.\n\n" +
                    "Tidak ingin memakai aksesibilitas? Ketuk \"Lanjut Manual\"."
            )
            .setPositiveButton("Buka Aksesibilitas") { _, _ ->
                setupDialogShowing = false
                openAccessibilitySettings()
            }
            .setNeutralButton("Info Aplikasi") { _, _ ->
                setupDialogShowing = false
                openAppInfo()
            }
            .setNegativeButton("Lanjut Manual") { _, _ ->
                setupDialogShowing = false
                manualFlow = true
                guideManualPermission()
            }
            .setOnCancelListener {
                setupDialogShowing = false
                cancelPendingFlow()
            }
            .show()
    }

    /**
     * Panduan manual bila pengguna tidak memakai layanan aksesibilitas.
     * Setelah pengguna kembali dari pengaturan, onResume() melanjutkan otomatis.
     */
    private fun guideManualPermission() {
        if (manualDialogShowing) return
        manualDialogShowing = true
        val devEnabled = MockPermissionHelper.isDeveloperOptionsEnabled(this)

        if (!devEnabled) {
            activeDialog = AlertDialog.Builder(this)
                .setTitle("Aktifkan Opsi Pengembang (Manual)")
                .setMessage(
                    "1. Buka \"Tentang Ponsel\" / \"About phone\".\n" +
                        "2. Ketuk \"Nomor bentukan\" / \"Build number\" 7 kali sampai muncul " +
                        "\"Anda sekarang menjadi pengembang\" / \"You are now a developer\".\n" +
                        "   • Xiaomi/Redmi: ketuk \"Versi MIUI\" / \"Versi OS\" (HyperOS).\n" +
                        "   • OPPO/realme: Tentang perangkat → \"Versi\".\n" +
                        "   • Vivo: Tentang ponsel → Informasi perangkat lunak → \"Nomor bentukan\".\n" +
                        "   • Infinix: Tentang ponsel → \"Build number\" / \"Nomor bentukan\".\n" +
                        "3. Kembali ke aplikasi ini — langkah berikutnya akan dibuka otomatis.\n\n" +
                        "Catatan: jika diminta kata sandi/PIN layar kunci, masukkan kata sandi Anda."
                )
                .setPositiveButton("Buka Tentang Ponsel") { _, _ ->
                    manualDialogShowing = false
                    openedAboutPhone = true
                    openAboutPhoneSettings()
                }
                .setNeutralButton("Opsi Pengembang") { _, _ ->
                    manualDialogShowing = false
                    openedDevSettings = true
                    openDeveloperSettings()
                }
                .setNegativeButton("Batal") { _, _ ->
                    manualDialogShowing = false
                    cancelPendingFlow()
                }
                .setOnCancelListener {
                    manualDialogShowing = false
                    cancelPendingFlow()
                }
                .show()
            return
        }

        val message = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            "1. Di layar Opsi Pengembang, cari \"Select mock location app\" / " +
                "\"Pilih aplikasi lokasi tiruan\" (biasanya di bagian Debugging).\n" +
                "2. Pilih \"${getString(R.string.app_name)}\".\n" +
                "3. Kembali ke aplikasi — lokasi virtual otomatis aktif."
        } else {
            "1. Di layar Opsi Pengembang, aktifkan \"Allow mock locations\" / \"Izinkan lokasi tiruan\".\n" +
                "2. Kembali ke aplikasi — lokasi virtual otomatis aktif."
        }
        activeDialog = AlertDialog.Builder(this)
            .setTitle("Izinkan Lokasi Virtual (Manual)")
            .setMessage(message)
            .setPositiveButton("Buka Opsi Pengembang") { _, _ ->
                manualDialogShowing = false
                openedDevSettings = true
                openDeveloperSettings()
            }
            .setNegativeButton("Batal") { _, _ ->
                manualDialogShowing = false
                cancelPendingFlow()
            }
            .setOnCancelListener {
                manualDialogShowing = false
                cancelPendingFlow()
            }
            .show()
    }

    private fun cancelPendingFlow() {
        prefs.edit()
            .putBoolean(PREF_PENDING_ACTIVE, false)
            .putBoolean(MockAutoClickService.PREF_FLOW_ACTIVE, false)
            .remove(MockAutoClickService.PREF_FLOW_RESULT)
            .apply()
        pendingStart = null
        manualFlow = false
        openedAboutPhone = false
        openedDevSettings = false
        setupDialogShowing = false
        manualDialogShowing = false
        resumeDialogShowing = false
        activeDialog = null
        updateStatus()
    }

    private fun openAccessibilitySettings() {
        val candidates = listOf(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in candidates) {
            try {
                startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
    }

    private fun openAppInfo() {
        try {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                }
            )
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    private fun openAboutPhoneSettings() {
        val candidates = listOf(
            Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in candidates) {
            try {
                startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
    }

    private fun openDeveloperSettings() {
        val candidates = listOf(
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
            Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in candidates) {
            try {
                startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
    }

    private fun stopMock() {
        val intent = Intent(this, MockLocationService::class.java).apply {
            action = MockLocationService.ACTION_STOP
        }
        startService(intent)
        tvStatus.setText(R.string.mock_status_off)
        updateStatus()
    }
}
