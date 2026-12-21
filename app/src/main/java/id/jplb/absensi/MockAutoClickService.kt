package id.jplb.absensi

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Layanan aksesibilitas yang membantu mengklik otomatis layar Pengaturan Android:
 *
 *  - Tentang Ponsel -> Informasi perangkat lunak / Versi -> Nomor bentukan (7x)
 *  - Opsi Pengembang -> Select mock location app -> Absensi Gudang JPLB
 *
 * Kompatibel dengan Samsung (One UI), Xiaomi/Redmi (MIUI/HyperOS),
 * Vivo (Funtouch/OriginOS), OPPO/realme (ColorOS), Infinix (XOS), dan Android standar.
 *
 * Layanan hanya bekerja ketika alur diaktifkan dari tombol "Aktifkan Lokasi"
 * (flag [PREF_FLOW_ACTIVE]). Di luar alur tersebut layanan tidak melakukan apa pun.
 */
class MockAutoClickService : AccessibilityService() {

    companion object {
        private const val PREF_NAME = "absensi_jplb"
        const val PREF_FLOW_ACTIVE = "auto_flow_active"
        const val PREF_FLOW_STARTED_AT = "auto_flow_started_at"
        const val PREF_FLOW_RESULT = "auto_flow_result"
        const val RESULT_SUCCESS = "success"
        const val RESULT_FAILED = "failed"

        private const val FLOW_TIMEOUT_MS = 300_000L
        private const val TAG = "MockAutoClick"

        /** Paket aplikasi Pengaturan di berbagai merek. */
        private val SETTINGS_PACKAGES = setOf(
            "com.android.settings",          // AOSP, Xiaomi/Redmi, Vivo, OPPO/realme, Infinix, dll.
            "com.samsung.android.settings",  // Samsung One UI
            "com.coloros.settings",          // ColorOS (beberapa versi)
            "com.oplus.settings",            // Oplus/ColorOS (beberapa versi)
            "com.vivo.settings",             // Funtouch/OriginOS (beberapa versi)
            "com.miui.settings",             // MIUI (beberapa versi)
            "com.transsion.settings"         // Infinix/Tecno/Itel (beberapa versi)
        )

        @Volatile
        private var connected = false

        /** Apakah layanan aksesibilitas sedang terhubung (aktif berjalan)? */
        fun isConnected(): Boolean = connected

        /** Apakah layanan aksesibilitas ini sedang diaktifkan pengguna? */
        fun isEnabled(context: Context): Boolean {
            return try {
                val enabled = Settings.Secure.getInt(
                    context.contentResolver,
                    Settings.Secure.ACCESSIBILITY_ENABLED,
                    0
                ) == 1
                if (!enabled) return false
                val services = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ) ?: return false
                val serviceClass = MockAutoClickService::class.java.name
                services.split(':').any { entry ->
                    if (!entry.startsWith(context.packageName + "/")) return@any false
                    val cls = entry.substringAfter('/')
                    cls.equals(serviceClass, ignoreCase = true) || cls.equals(".MockAutoClickService", ignoreCase = true)
                }
            } catch (_: Exception) {
                false
            }
        }

        fun isFlowActive(context: Context): Boolean =
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getBoolean(PREF_FLOW_ACTIVE, false)

        fun startFlow(context: Context) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean(PREF_FLOW_ACTIVE, true)
                .putLong(PREF_FLOW_STARTED_AT, System.currentTimeMillis())
                .remove(PREF_FLOW_RESULT)
                .apply()
        }

        fun stopFlow(context: Context) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean(PREF_FLOW_ACTIVE, false)
                .apply()
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var handleQueued = false
    private val handleRunnable = Runnable {
        handleQueued = false
        handleScreen()
    }

    private var lastDevLaunchAt = 0L
    private var awaitingChooserUntil = 0L
    private var chooserPickedAt = 0L
    private var buildTapCount = 0
    private var masterSwitchClicks = 0
    private var devSwipeCount = 0
    private var idleSwipeCount = 0
    private var lastSwipeSignature = ""

    private val devOptionsTitles = listOf(
        "developer options", "opsi pengembang", "opsi developer", "developer option"
    )
    private val selectMockLabels = listOf(
        "select mock location app",
        "pilih aplikasi lokasi tiruan",
        "aplikasi lokasi tiruan",
        "pilih aplikasi lokasi palsu",
        "aplikasi lokasi palsu",
        "select mock location",
        "mock location app",
        "aplikasi mock location",
        "pilih aplikasi mock location"
    )
    private val softwareInfoLabels = listOf(
        "software information",
        "informasi perangkat lunak",
        "informasi software",
        "version information",
        "informasi versi",
        "system information",
        "informasi sistem",
        "detailed info",
        "info terperinci",
        "spesifikasi lengkap",
        "semua spesifikasi",
        "all specs",
        "device details",
        "detail perangkat"
    )
    private val buildNumberLabels = listOf(
        "build number",
        "nomor bentukan",
        "nomor build",
        "build versi",
        "miui version",
        "versi miui",
        "hyperos version",
        "versi hyperos",
        "os version",
        "versi os",
        "software version",
        "versi perangkat lunak",
        "versi software",
        "funtouch os version",
        "versi funtouch os",
        "funtouch version",
        "coloros version",
        "versi coloros",
        "realme ui version",
        "versi realme ui",
        "oxygenos version",
        "versi oxygenos",
        "xos version",
        "versi xos",
        "hi os version",
        "versi hi os",
        "version",
        "versi"
    )
    private val aboutPhoneLabels = listOf(
        "about phone",
        "about device",
        "about tablet",
        "tentang ponsel",
        "tentang telepon",
        "tentang perangkat",
        "tentang tablet",
        "info perangkat",
        "informasi perangkat",
        "device information"
    )
    private val allowDevDialogLabels = listOf(
        "allow development settings",
        "izinkan pengaturan pengembang",
        "turn on developer options",
        "aktifkan opsi pengembang",
        "allow developer options",
        "enable developer options",
        "development settings",
        "pengaturan pengembang",
        "developer options are for",
        "opsi pengembang hanya untuk"
    )
    private val masterSwitchLabels = listOf(
        "use developer options",
        "enable developer options",
        "turn on developer options",
        "gunakan opsi pengembang",
        "aktifkan opsi pengembang",
        "developer options",
        "opsi pengembang"
    )
    private val passwordLabels = listOf(
        "password", "kata sandi", "sandi", "verifikasi", "verify",
        "identitas", "identity", "pola", "pattern", "sidik jari", "fingerprint",
        "wajah", "face unlock"
    )
    private val verifyScreenLabels = listOf(
        "draw your current pattern",
        "confirm pattern",
        "confirm your pattern",
        "draw pattern",
        "draw pattern to unlock",
        "pola anda",
        "gambar pola",
        "konfirmasi pola",
        "enter your pin",
        "masukkan pin",
        "enter password",
        "masukkan kata sandi",
        "verify your identity",
        "verifikasi identitas",
        "fingerprint",
        "sidik jari",
        "face unlock",
        "pengenalan wajah"
    )
    private val positiveButtonLabels = setOf(
        "ok", "okay", "allow", "turn on", "yes", "confirm", "continue", "set", "save",
        "done", "apply", "izinkan", "aktifkan", "ya", "lanjutkan", "setuju", "simpan",
        "terapkan", "selesai", "benar"
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        connected = true
        Log.d(TAG, "connected flow=${isFlowActive(this)}")
        if (isFlowActive(this)) scheduleNext(600)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !isFlowActive(this)) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg !in SETTINGS_PACKAGES) return
        // Tunggu UI tenang sebentar sebelum menganalisis layar.
        if (!handleQueued) {
            handleQueued = true
            handler.postDelayed(handleRunnable, 350)
        }
    }

    override fun onInterrupt() {
    }

    override fun onDestroy() {
        Log.d(TAG, "destroyed flow=${isFlowActive(this)}")
        connected = false
        handler.removeCallbacksAndMessages(null)
        handleQueued = false
        // Flag alur sengaja tidak dihapus di sini: bila layanan hanya di-bind ulang
        // oleh sistem, alur bisa dilanjutkan; bila dinonaktifkan pengguna, activity
        // akan menampilkan panduan aktifkan ulang.
        super.onDestroy()
    }

    private fun scheduleNext(delayMs: Long) {
        handler.removeCallbacks(handleRunnable)
        handleQueued = true
        handler.postDelayed(handleRunnable, delayMs)
    }

    private fun handleScreen() {
        val prefs = getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(PREF_FLOW_ACTIVE, false)) return
        val startedAt = prefs.getLong(PREF_FLOW_STARTED_AT, 0L)
        if (startedAt > 0L && System.currentTimeMillis() - startedAt > FLOW_TIMEOUT_MS) {
            finishFlow(false)
            return
        }

        if (MockPermissionHelper.isMockLocationAllowed(this)) {
            finishFlow(true)
            return
        }

        val root = rootInActiveWindow
        if (root == null) {
            scheduleNext(700)
            return
        }
        val pkg = root.packageName?.toString()
        if (pkg == null || pkg !in SETTINGS_PACKAGES) {
            // Bukan layar Pengaturan (mis. dialog sistem atau keyboard); tunggu.
            scheduleNext(800)
            return
        }

        val nodes = collectNodes(root)
        val labels = nodes.map { nodeLabel(it) }.filter { it.isNotEmpty() }
        val lowerLabels = labels.map { it.lowercase() }
        val devEnabled = MockPermissionHelper.isDeveloperOptionsEnabled(this)
        val now = System.currentTimeMillis()

        // 1. Dialog kata sandi/PIN/verifikasi saat mengaktifkan Opsi Pengembang:
        //    tunggu pengguna mengetik. (Kolom pencarian biasa tidak dianggap dialog.)
        val editNodes = nodes.filter { it.className?.toString()?.contains("EditText") == true }
        val passwordPrompt = !devEnabled && editNodes.isNotEmpty() && (
            editNodes.any { it.isPassword || it.isFocused } ||
                lowerLabels.any { l -> passwordLabels.any { key -> l.contains(key) } }
            )
        // Layar verifikasi kunci layar (pola/PIN/sandi/biometrik), mis. Samsung One UI
        // setelah 7x ketuk Build number atau saat menyalakan saklar Opsi Pengembang.
        // Auto-klik tidak bisa menggambar pola; tunggu pengguna menyelesaikannya.
        val verifyPrompt = !devEnabled && lowerLabels.any { l ->
            verifyScreenLabels.any { key -> l == key || l.contains(key) }
        }
        if (passwordPrompt || verifyPrompt) {
            buildTapCount = 0
            idleSwipeCount = 0
            lastSwipeSignature = ""
            if (verifyPrompt) Log.d(TAG, "waiting for user verification")
            scheduleNext(1000)
            return
        }

        val positive = findPositiveButton(nodes)

        // 2. Dialog konfirmasi "Allow development settings?" / "Izinkan pengaturan pengembang?"
        val dialogAboutDev = allowDevDialogLabels.any { key ->
            lowerLabels.any { it.contains(key) }
        }
        if (dialogAboutDev && positive != null) {
            Log.d(TAG, "click allow-development dialog")
            clickNode(positive, nodes)
            scheduleNext(900)
            return
        }

        val appName = getString(R.string.app_name)
        val myPackage = packageName
        // Utamakan pencocokan nama paket (lebih akurat bila ada aplikasi lain bernama sama),
        // lalu nama aplikasi.
        val appNode = nodes.firstOrNull { n ->
            nodeLabel(n).equals(myPackage, ignoreCase = true)
        } ?: nodes.firstOrNull { n ->
            nodeLabel(n).equals(appName, ignoreCase = true)
        }
        val selectMockNode = nodes.firstOrNull { n ->
            val l = nodeLabel(n).lowercase()
            l.isNotEmpty() && selectMockLabels.any { l == it || l.contains(it) }
        }
        val buildNode = nodes.firstOrNull { n ->
            val l = nodeLabel(n).lowercase()
            l.isNotEmpty() && buildNumberLabels.any { key ->
                l == key || l.startsWith("$key ") || l.startsWith("$key:")
            }
        }
        val softwareNode = nodes.firstOrNull { n ->
            val l = nodeLabel(n).lowercase()
            l.isNotEmpty() && softwareInfoLabels.any { l == it || l.startsWith("$it ") }
        }
        val onAboutScreen = lowerLabels.any { l -> aboutPhoneLabels.any { l == it } }
        val hasNothingRow = lowerLabels.any { it == "nothing" || it == "tidak ada" || it == "none" }
        val onChooser = appNode != null || hasNothingRow
        val titleIsDev = lowerLabels.any { l -> devOptionsTitles.any { l == it } }
        // Judul bisa hilang saat daftar digulir; baris "Select mock location app"
        // hanya ada di layar Opsi Pengembang (bukan di layar pemilih aplikasi).
        val isDevScreen = titleIsDev || (selectMockNode != null && !onChooser)
        val masterSwitch = if (isDevScreen) findMasterSwitch(nodes) else null
        if (!isDevScreen) devSwipeCount = 0
        Log.d(
            TAG,
            "screen pkg=$pkg devEnabled=$devEnabled isDev=$isDevScreen appNode=${appNode != null} " +
                "selectMock=${selectMockNode != null} build=${buildNode != null} " +
                "software=${softwareNode != null} about=$onAboutScreen chooser=$onChooser " +
                "labels=${labels.take(12)}"
        )
        if (buildNode != null) Log.d(TAG, "buildNode=${describeNode(buildNode)}")
        if (softwareNode != null) Log.d(TAG, "softwareNode=${describeNode(softwareNode)}")
        if (selectMockNode != null) Log.d(TAG, "selectMockNode=${describeNode(selectMockNode)}")
        if (appNode != null) Log.d(TAG, "appNode=${describeNode(appNode)}")

        // 3. Layar pemilih aplikasi mock location (daftar aplikasi, biasanya ada "Nothing").
        //    Sebagian merek memakai dialog pilihan + tombol OK/Confirm.
        val chooserVisible = onChooser || now < awaitingChooserUntil
        if (chooserPickedAt > 0L) {
            if (chooserVisible && positive != null && now - chooserPickedAt < 5000L) {
                Log.d(TAG, "confirm chooser")
                chooserPickedAt = 0L
                clickNode(positive, nodes)
                scheduleNext(900)
                return
            }
            if (now - chooserPickedAt > 5000L) chooserPickedAt = 0L
        }
        if (appNode != null && (now < awaitingChooserUntil || !isDevScreen)) {
            awaitingChooserUntil = 0L
            chooserPickedAt = now
            Log.d(TAG, "click our app in chooser")
            clickNode(appNode, nodes)
            scheduleNext(800)
            return
        }

        // 4. Layar Opsi Pengembang.
        if (isDevScreen) {
            buildTapCount = 0
            // Saklar utama Opsi Pengembang (SwitchBar di bagian atas layar).
            if (masterSwitch != null && !masterSwitch.isChecked) {
                if (masterSwitchClicks < 3) {
                    masterSwitchClicks++
                    Log.d(TAG, "toggle master switch #$masterSwitchClicks")
                    clickNode(masterSwitch, nodes)
                    scheduleNext(900)
                    return
                }
            } else {
                masterSwitchClicks = 0
            }
            if (selectMockNode != null) {
                awaitingChooserUntil = now + 10_000L
                chooserPickedAt = 0L
                Log.d(TAG, "click select mock location app")
                clickNode(selectMockNode, nodes)
                scheduleNext(900)
                return
            }
            // Gulir daftar Opsi Pengembang sampai "Select mock location app" terlihat.
            // Gunakan gesture usap (bukan ACTION_SCROLL_FORWARD) karena di beberapa
            // perangkat (mis. Samsung One UI 9) aksi scroll tidak menggerakkan daftar.
            if (devSwipeCount >= 45) {
                Log.d(TAG, "dev list exhausted")
                finishFlow(false)
                return
            }
            devSwipeCount++
            Log.d(TAG, "dev swipe #$devSwipeCount")
            swipeUp()
            scheduleNext(750)
            return
        }

        // 5. Opsi Pengembang belum aktif: aktifkan lewat Nomor bentukan / Versi (7x).
        if (!devEnabled) {
            if (buildNode != null) {
                if (buildTapCount >= 12) {
                    finishFlow(false)
                    return
                }
                buildTapCount++
                Log.d(TAG, "tap build number #$buildTapCount")
                clickNode(buildNode, nodes)
                scheduleNext(650)
                return
            }
            if (softwareNode != null) {
                Log.d(TAG, "open software/version information")
                clickNode(softwareNode, nodes)
                scheduleNext(900)
                return
            }
            if (!onAboutScreen) {
                val aboutRow = nodes.firstOrNull { n ->
                    val l = nodeLabel(n).lowercase()
                    aboutPhoneLabels.any { l == it || l.startsWith("$it ") }
                }
                if (aboutRow != null) {
                    Log.d(TAG, "open about phone")
                    clickNode(aboutRow, nodes)
                    scheduleNext(900)
                    return
                }
            }
            // Gulir layar (Tentang Ponsel / Detail perangkat / daftar Pengaturan)
            // bila "Software information"/"Build number" belum terlihat.
            val signature = labels.joinToString("|")
            if (signature == lastSwipeSignature) {
                idleSwipeCount++
            } else {
                idleSwipeCount = 0
                lastSwipeSignature = signature
            }
            if (idleSwipeCount >= 6) {
                Log.d(TAG, "no progress while scrolling to build number")
                finishFlow(false)
                return
            }
            Log.d(TAG, "about swipe idle=$idleSwipeCount")
            swipeUp()
            scheduleNext(800)
            return
        }

        // 6. Opsi Pengembang sudah aktif tetapi belum di layar Opsi Pengembang:
        //    buka Opsi Pengembang (mis. setelah menyalakan dari Nomor bentukan / dialog sandi).
        if (now < awaitingChooserUntil) {
            // Daftar pemilih aplikasi mungkin masih dimuat.
            scheduleNext(500)
            return
        }
        val devRow = nodes.firstOrNull { n ->
            val l = nodeLabel(n).lowercase()
            l.isNotEmpty() && devOptionsTitles.any { l == it } &&
                (n.isClickable || isClickableAncestor(n))
        }
        if (devRow != null && now - lastDevLaunchAt > 1500L) {
            lastDevLaunchAt = now
            Log.d(TAG, "click developer options row")
            clickNode(devRow, nodes)
            scheduleNext(900)
            return
        }
        if (now - lastDevLaunchAt > 2000L) {
            openDeveloperOptions()
            scheduleNext(1200)
        } else {
            scheduleNext(600)
        }
    }

    private fun collectNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            out.add(n)
            val count = try { n.childCount } catch (_: Exception) { 0 }
            for (i in 0 until count) {
                val child = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
                stack.add(child)
            }
        }
        return out
    }

    private fun nodeLabel(node: AccessibilityNodeInfo): String {
        val text = try { node.text?.toString() } catch (_: Exception) { null }
        val desc = try { node.contentDescription?.toString() } catch (_: Exception) { null }
        return (text ?: desc ?: "").trim()
    }

    private fun describeNode(node: AccessibilityNodeInfo): String {
        val r = Rect()
        try { node.getBoundsInScreen(r) } catch (_: Exception) { }
        return "\"${nodeLabel(node).take(40)}\" cls=${node.className?.toString()?.substringAfterLast('.')} " +
            "id=${node.viewIdResourceName?.substringAfterLast('/')} click=${node.isClickable} " +
            "en=${node.isEnabled} bounds=$r"
    }

    private fun isClickableAncestor(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = try { node.parent } catch (_: Exception) { null }
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur.isClickable && cur.isEnabled) return true
            cur = try { cur.parent } catch (_: Exception) { null }
            depth++
        }
        return false
    }

    private fun findPositiveButton(nodes: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val byId = nodes.firstOrNull { n ->
            n.viewIdResourceName == "android:id/button1" &&
                (n.isClickable || n.className?.toString()?.contains("Button") == true)
        }
        if (byId != null) return byId
        return nodes.firstOrNull { n ->
            val l = nodeLabel(n).lowercase().trimEnd('.', '!', ' ')
            l in positiveButtonLabels &&
                (n.isClickable || n.className?.toString()?.contains("Button") == true)
        }
    }

    private fun findMasterSwitch(nodes: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        val byId = nodes.firstOrNull { n ->
            n.isCheckable && n.viewIdResourceName?.contains("switchbar", ignoreCase = true) == true
        }
        if (byId != null) return byId
        val byLabel = nodes.firstOrNull { n ->
            if (!n.isCheckable) return@firstOrNull false
            val l = nodeLabel(n).lowercase()
            masterSwitchLabels.any { key -> l == key || l.contains(key) }
        }
        if (byLabel != null) return byLabel
        // SwitchBar di beberapa merek (mis. Samsung One UI 9) memakai id "switch_widget"
        // dan berupa baris berlabel "Developer options" + "On/Off". Hanya cocokkan switch
        // yang baris induknya berlabel judul Opsi Pengembang, supaya switch preferensi lain
        // yang kebetulan tergulir ke atas layar tidak ikut terklik.
        for (n in nodes) {
            if (!n.isCheckable || !n.isEnabled) continue
            val cls = n.className?.toString() ?: ""
            if (!cls.contains("Switch") && !cls.contains("Toggle") && !cls.contains("CheckBox")) continue
            var cur: AccessibilityNodeInfo? = try { n.parent } catch (_: Exception) { null }
            var depth = 0
            while (cur != null && depth < 2) {
                val inRow = subtreeLabels(cur, 8)
                if (inRow.any { l -> masterSwitchLabels.any { key -> l == key || l.startsWith("$key ") } }) {
                    return n
                }
                cur = try { cur.parent } catch (_: Exception) { null }
                depth++
            }
        }
        return null
    }

    private fun subtreeLabels(node: AccessibilityNodeInfo, limit: Int = 12): List<String> {
        val out = ArrayList<String>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.add(node)
        while (stack.isNotEmpty() && out.size < limit) {
            val n = stack.removeLast()
            val l = nodeLabel(n).lowercase()
            if (l.isNotEmpty()) out.add(l)
            val count = try { n.childCount } catch (_: Exception) { 0 }
            for (i in 0 until count) {
                val child = try { n.getChild(i) } catch (_: Exception) { null } ?: continue
                stack.add(child)
            }
        }
        return out
    }

    private fun clickNode(
        node: AccessibilityNodeInfo,
        allNodes: List<AccessibilityNodeInfo>? = null
    ): Boolean {
        val origin = describeNode(node)
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 12) {
            if (cur.isClickable && cur.isEnabled) {
                val ok = try {
                    cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } catch (_: Exception) {
                    false
                }
                Log.d(TAG, "click ancestor d=$depth ${describeNode(cur)} -> $ok")
                if (ok) return true
            }
            cur = try { cur.parent } catch (_: Exception) { null }
            depth++
        }
        val rect = Rect()
        try {
            node.getBoundsInScreen(rect)
        } catch (_: Exception) {
            return false
        }
        if (rect.width() <= 0 || rect.height() <= 0) return false
        val cx = rect.exactCenterX()
        val cy = rect.exactCenterY()
        // Cadangan 1: cari node clickable lain yang area-nya mencakup titik tengah node
        // (mis. baris preferensi Android 14 yang node clickable-nya bukan induk langsung).
        if (allNodes != null) {
            val candidate = allNodes
                .filter { it.isClickable && it.isEnabled }
                .mapNotNull { n ->
                    val r = Rect()
                    try {
                        n.getBoundsInScreen(r)
                    } catch (_: Exception) {
                        return@mapNotNull null
                    }
                    if (r.contains(cx.toInt(), cy.toInt())) n to r else null
                }
                .minByOrNull { (_, r) -> r.width().toLong() * r.height().toLong() }
            if (candidate != null) {
                val ok = try {
                    candidate.first.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } catch (_: Exception) {
                    false
                }
                Log.d(TAG, "click hit-test ${describeNode(candidate.first)} -> $ok")
                if (ok) return true
            }
        }
        // Cadangan 2: ketuk koordinat tengah node dengan gesture.
        return try {
            val path = Path().apply {
                moveTo(cx, cy)
                lineTo(cx + 1f, cy + 1f)
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
                .build()
            val ok = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    Log.d(TAG, "gesture completed $origin")
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    Log.d(TAG, "gesture cancelled $origin")
                }
            }, null)
            Log.d(TAG, "gesture tap $origin -> $ok")
            ok
        } catch (_: Exception) {
            false
        }
    }

    private fun swipeUp() {
        try {
            val dm = resources.displayMetrics
            val x = dm.widthPixels / 2f
            val path = Path().apply {
                moveTo(x, dm.heightPixels * 0.72f)
                lineTo(x, dm.heightPixels * 0.32f)
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 260))
                .build()
            dispatchGesture(gesture, null, null)
        } catch (_: Exception) {
        }
    }

    private fun openDeveloperOptions() {
        lastDevLaunchAt = System.currentTimeMillis()
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            })
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            } catch (_: Exception) {
            }
        }
    }

    private fun finishFlow(success: Boolean) {
        Log.d(TAG, "finishFlow success=$success")
        handler.removeCallbacks(handleRunnable)
        handleQueued = false
        getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(PREF_FLOW_ACTIVE, false)
            .putString(PREF_FLOW_RESULT, if (success) RESULT_SUCCESS else RESULT_FAILED)
            .apply()
        val intent = Intent(this, MockLocationActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        }
        try {
            startActivity(intent)
        } catch (_: Exception) {
        }
    }
}
