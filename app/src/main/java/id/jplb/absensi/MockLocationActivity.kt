package id.jplb.absensi

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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

    private lateinit var etLat: EditText
    private lateinit var etLng: EditText
    private lateinit var tvStatus: TextView
    private lateinit var tvPermission: TextView
    private lateinit var favContainer: LinearLayout
    private val prefs by lazy { getSharedPreferences("absensi_jplb", Context.MODE_PRIVATE) }

    private var pendingStart: Pair<Double, Double>? = null
    private var awaitingMockPermission = false
    private var openedAboutPhone = false
    private var openedDevSettings = false
    private var checkingPermission = false

    private val requestLocation = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.all { it }) {
            pendingStart?.let { (lat, lng) ->
                pendingStart = null
                doStart(lat, lng)
            }
        } else {
            pendingStart = null
            Toast.makeText(this, "Izin lokasi diperlukan untuk mengaktifkan lokasi virtual", Toast.LENGTH_LONG).show()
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

    override fun onResume() {
        super.onResume()
        renderFavorites()
        updateStatus()
        if (!awaitingMockPermission) return

        if (MockPermissionHelper.isMockLocationAllowed(this)) {
            awaitingMockPermission = false
            openedAboutPhone = false
            openedDevSettings = false
            val pending = pendingStart
            pendingStart = null
            Toast.makeText(this, "Izin lokasi virtual aktif", Toast.LENGTH_SHORT).show()
            if (pending != null && !MockLocationService.isRunning) {
                doStart(pending.first, pending.second)
            }
        } else if ((openedAboutPhone || openedDevSettings) &&
            MockPermissionHelper.isDeveloperOptionsEnabled(this)
        ) {
            // Pengguna baru saja menyalakan Opsi Pengembang; lanjut ke langkah memilih aplikasi.
            openedAboutPhone = false
            openedDevSettings = false
            guideMockPermission()
        }
    }

    private fun updateStatus() {
        tvStatus.setText(if (MockLocationService.isRunning) R.string.mock_status_on else R.string.mock_status_off)
        val allowed = MockPermissionHelper.isMockLocationAllowed(this)
        tvPermission.text = when {
            allowed -> "Izin lokasi virtual: AKTIF"
            !MockPermissionHelper.isDeveloperOptionsEnabled(this) ->
                "Izin lokasi virtual: belum aktif (Opsi Pengembang belum dinyalakan)"
            else ->
                "Izin lokasi virtual: belum aktif (pilih aplikasi ini di Opsi Pengembang)"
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
        ensureNotificationPermission()
        if (!hasLocationPermission()) {
            pendingStart = lat to lng
            requestLocation.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
            return
        }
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
                    pendingStart = lat to lng
                    guideMockPermission()
                }
            }
        }.start()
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
     * Panduan bertahap bila izin tidak bisa diaktifkan otomatis.
     * Setelah pengguna kembali dari pengaturan, onResume() melanjutkan otomatis.
     */
    private fun guideMockPermission() {
        awaitingMockPermission = true
        val devEnabled = MockPermissionHelper.isDeveloperOptionsEnabled(this)

        if (!devEnabled) {
            AlertDialog.Builder(this)
                .setTitle("Aktifkan Opsi Pengembang")
                .setMessage(
                    "Opsi Pengembang belum aktif.\n\n" +
                        "Cara tercepat: buka Opsi Pengembang, lalu nyalakan saklar \"Use developer options\" / " +
                        "\"Opsi pengembang\" di bagian atas.\n\n" +
                        "Jika layar Opsi Pengembang tidak bisa dibuka: buka Tentang Ponsel, lalu ketuk " +
                        "\"Nomor bentukan\" / \"Build number\" 7 kali sampai muncul \"Anda sekarang menjadi pengembang\". " +
                        "(Samsung: Tentang ponsel → Informasi perangkat lunak).\n\n" +
                        "Android tidak mengizinkan aplikasi menyalakan Opsi Pengembang secara diam-diam tanpa root. " +
                        "Setelah Anda menyalakannya, aplikasi otomatis melanjutkan langkah berikutnya."
                )
                .setPositiveButton("Buka Opsi Pengembang") { _, _ ->
                    openedDevSettings = true
                    openDeveloperSettings()
                }
                .setNeutralButton("Tentang Ponsel") { _, _ ->
                    openedAboutPhone = true
                    openAboutPhoneSettings()
                }
                .setNegativeButton("Batal") { _, _ -> cancelPendingPermission() }
                .setOnCancelListener { cancelPendingPermission() }
                .show()
            return
        }

        val message = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            "Opsi Pengembang sudah aktif.\n\n" +
                "Di layar berikut, cari \"Select mock location app\" / \"Aplikasi lokasi tiruan\", " +
                "lalu pilih \"${getString(R.string.app_name)}\".\n\n" +
                "Setelah dipilih, kembali ke aplikasi — lokasi virtual akan otomatis aktif."
        } else {
            "Opsi Pengembang sudah aktif.\n\n" +
                "Di layar berikut, aktifkan \"Allow mock locations\" / \"Izinkan lokasi tiruan\".\n\n" +
                "Setelah itu kembali ke aplikasi — lokasi virtual akan otomatis aktif."
        }
        AlertDialog.Builder(this)
            .setTitle("Izinkan Lokasi Virtual")
            .setMessage(message)
            .setPositiveButton("Buka Opsi Pengembang") { _, _ -> openDeveloperSettings() }
            .setNegativeButton("Batal") { _, _ -> cancelPendingPermission() }
            .setOnCancelListener { cancelPendingPermission() }
            .show()
    }

    private fun cancelPendingPermission() {
        pendingStart = null
        awaitingMockPermission = false
        openedAboutPhone = false
        openedDevSettings = false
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
