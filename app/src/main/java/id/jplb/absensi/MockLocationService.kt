package id.jplb.absensi

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Menyuntikkan lokasi uji ke provider GPS dan Network.
 * Pendekatan mengikuti FakeTraveler / Android-Mock-Location (GPL).
 * Disesuaikan agar bekerja di Android S (API 31) ke atas.
 */
class MockLocationService : Service() {

    companion object {
        const val ACTION_START = "id.jplb.absensi.START_MOCK"
        const val ACTION_STOP = "id.jplb.absensi.STOP_MOCK"
        const val ACTION_STATE_CHANGED = "id.jplb.absensi.MOCK_STATE_CHANGED"
        const val EXTRA_LAT = "lat"
        const val EXTRA_LNG = "lng"
        private const val CHANNEL_ID = "mock_location"
        private const val NOTIFICATION_ID = 91
        private const val TAG = "MockLocationService"
        private const val PREF_NAME = "absensi_jplb"

        @Volatile
        var isRunning = false
            private set
    }

    private lateinit var locationManager: LocationManager
    private var mockThread: Thread? = null
    @Volatile
    private var running = false
    @Volatile
    private var lat = AppConfig.DEFAULT_MOCK_LAT
    @Volatile
    private var lng = AppConfig.DEFAULT_MOCK_LNG

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        createChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> handleStart(intent)
            ACTION_STOP -> {
                stopMock()
                @Suppress("DEPRECATION")
                stopForeground(true)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun handleStart(intent: Intent) {
        val prefs = getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        lat = intent.getDoubleExtra(
            EXTRA_LAT,
            prefs.getString("mock_lat", AppConfig.DEFAULT_MOCK_LAT.toString())?.toDoubleOrNull()
                ?: AppConfig.DEFAULT_MOCK_LAT
        )
        lng = intent.getDoubleExtra(
            EXTRA_LNG,
            prefs.getString("mock_lng", AppConfig.DEFAULT_MOCK_LNG.toString())?.toDoubleOrNull()
                ?: AppConfig.DEFAULT_MOCK_LNG
        )

        val hasPermission = ContextCompat.checkSelfPermission(
            this, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasPermission) {
            notifyOnMain("Izin lokasi diperlukan untuk mengaktifkan lokasi virtual.")
            stopSelf()
            return
        }

        if (!MockPermissionHelper.isMockLocationAllowed(this)) {
            notifyOnMain("Izin lokasi virtual belum aktif. Pilih aplikasi ini di Opsi Pengembang.")
            try {
                startActivity(Intent(this, MockLocationActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            } catch (_: Exception) {
            }
            stopSelf()
            return
        }

        try {
            startForeground(NOTIFICATION_ID, buildNotification())
        } catch (e: Exception) {
            Log.e(TAG, "Gagal start foreground", e)
            notifyOnMain("Lokasi virtual gagal dijalankan.")
            stopSelf()
            return
        }

        startMock()
    }

    private fun startMock() {
        if (running) return
        running = true
        isRunning = true
        MockTileService.requestUpdate(this)
        notifyStateChanged()

        mockThread = Thread {
            try {
                addTestProvider(LocationManager.GPS_PROVIDER, true)
                addTestProvider(LocationManager.NETWORK_PROVIDER, false)
                enableProviderSafe(LocationManager.GPS_PROVIDER)
                enableProviderSafe(LocationManager.NETWORK_PROVIDER)

                while (running) {
                    val now = System.currentTimeMillis()
                    val elapsed = SystemClock.elapsedRealtimeNanos()

                    val gpsLoc = Location(LocationManager.GPS_PROVIDER).apply {
                        latitude = lat
                        longitude = lng
                        accuracy = 5f
                        altitude = 12.5
                        time = now
                        elapsedRealtimeNanos = elapsed
                    }
                    val netLoc = Location(LocationManager.NETWORK_PROVIDER).apply {
                        latitude = lat
                        longitude = lng
                        accuracy = 5f
                        time = now
                        elapsedRealtimeNanos = elapsed
                    }

                    locationManager.setTestProviderLocation(LocationManager.GPS_PROVIDER, gpsLoc)
                    try {
                        locationManager.setTestProviderLocation(LocationManager.NETWORK_PROVIDER, netLoc)
                    } catch (e: Exception) {
                        Log.d(TAG, "network provider: ${e.message}")
                    }
                    Thread.sleep(500)
                }
            } catch (se: SecurityException) {
                Log.e(TAG, "Mock location ditolak", se)
                running = false
                isRunning = false
                Handler(Looper.getMainLooper()).post {
                    Toast.makeText(
                        applicationContext,
                        "Lokasi virtual ditolak. Buka Developer options → Select mock location app → pilih aplikasi ini.",
                        Toast.LENGTH_LONG
                    ).show()
                    openMockLocationSettings()
                    stopSelf()
                }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (e: Exception) {
                Log.e(TAG, "Mock location error", e)
            } finally {
                removeProviderSafe(LocationManager.GPS_PROVIDER)
                removeProviderSafe(LocationManager.NETWORK_PROVIDER)
                running = false
                isRunning = false
                MockTileService.requestUpdate(this@MockLocationService)
                notifyStateChanged()
            }
        }.also { it.start() }
    }

    private fun stopMock() {
        running = false
        mockThread?.interrupt()
        mockThread = null
        removeProviderSafe(LocationManager.GPS_PROVIDER)
        removeProviderSafe(LocationManager.NETWORK_PROVIDER)
        isRunning = false
        MockTileService.requestUpdate(this)
        notifyStateChanged()
    }

    private fun notifyStateChanged() {
        try {
            sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName))
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        stopMock()
        super.onDestroy()
    }

    private fun enableProviderSafe(provider: String) {
        try {
            locationManager.setTestProviderEnabled(provider, true)
        } catch (e: Exception) {
            Log.d(TAG, "enable $provider: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun addTestProvider(provider: String, fine: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val props = ProviderProperties.Builder()
                .setPowerUsage(
                    if (fine) ProviderProperties.POWER_USAGE_HIGH
                    else ProviderProperties.POWER_USAGE_LOW
                )
                .setAccuracy(
                    if (fine) ProviderProperties.ACCURACY_FINE
                    else ProviderProperties.ACCURACY_COARSE
                )
                .setHasNetworkRequirement(true)
                .setHasSatelliteRequirement(fine)
                .setHasCellRequirement(false)
                .build()
            locationManager.addTestProvider(provider, props)
        } else {
            @Suppress("DEPRECATION")
            locationManager.addTestProvider(
                provider,
                true,
                fine,
                false,
                false,
                fine,
                fine,
                fine,
                if (fine) ProviderProperties.POWER_USAGE_HIGH
                else ProviderProperties.POWER_USAGE_LOW,
                if (fine) ProviderProperties.ACCURACY_FINE
                else ProviderProperties.ACCURACY_COARSE
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun removeProviderSafe(provider: String) {
        try {
            locationManager.removeTestProvider(provider)
        } catch (e: Exception) {
            Log.d(TAG, "removeTestProvider($provider): ${e.message}")
        }
    }

    /** Buka halaman Developer options (tempat memilih Mock location app). */
    private fun openMockLocationSettings() {
        val candidates = listOf(
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
            Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                return
            } catch (e: Exception) {
                Log.d(TAG, "open settings gagal: ${e.message}")
            }
        }
    }

    private fun notifyOnMain(message: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Mock Location", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MockLocationActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_myplaces)
            .setContentTitle(getString(R.string.mock_notif_title))
            .setContentText("$lat, $lng")
            .setContentIntent(pi)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.notif_stop),
                PendingIntent.getService(
                    this, 2,
                    Intent(this, MockLocationService::class.java).apply {
                        action = ACTION_STOP
                    },
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            .setOngoing(true)
            .build()
    }
}
