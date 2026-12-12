package com.sugionoofficial.aislot

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Environment
import android.provider.Settings
import android.view.Gravity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.ScrollView
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {
    private lateinit var statusView: TextView
    private lateinit var overlayStatusView: TextView
    private lateinit var updateButton: Button
    private lateinit var downloadCard: LinearLayout
    private lateinit var downloadStatusView: TextView
    private lateinit var downloadProgressBar: ProgressBar
    private lateinit var installButton: Button
    private val downloadHandler = Handler(Looper.getMainLooper())
    private var activeDownloadId = -1L
    private var installReady = false
    private val downloadPoll = object : Runnable {
        override fun run() { refreshDownloadProgress() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        requestNotificationPermissionIfNeeded()
        UpdateScheduler.schedule(this)
        handleUpdateIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUpdateIntent(intent)
    }

    private fun handleUpdateIntent(intent: Intent?) {
        val installUri = intent?.getStringExtra(EXTRA_INSTALL_URI)
        if (!installUri.isNullOrBlank()) {
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(Uri.parse(installUri), "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try { startActivity(installIntent) } catch (_: Exception) {
                statusView.text = "Tidak dapat membuka pemasang APK. Buka file APK dari unduhan."
            }
            intent?.removeExtra(EXTRA_INSTALL_URI)
            return
        }
        val apkUrl = intent?.getStringExtra(EXTRA_DOWNLOAD_URL)
        if (!apkUrl.isNullOrBlank()) {
            downloadUpdate(apkUrl, intent.getStringExtra(EXTRA_SHA256) ?: "")
            intent.removeExtra(EXTRA_DOWNLOAD_URL)
            intent.removeExtra(EXTRA_SHA256)
        }
    }

    private fun downloadUpdate(apkUrl: String, expectedSha256: String) {
        if (!expectedSha256.matches(Regex("(?i)^[a-f0-9]{64}$"))) { statusView.text = "Update diblokir: checksum SHA-256 tidak valid."; return }
        try {
            val prefs = getSharedPreferences(DownloadCompleteReceiver.PREFS, MODE_PRIVATE)
            val savedId = prefs.getLong(DownloadCompleteReceiver.KEY_DOWNLOAD_ID, -1L)
            val savedHash = prefs.getString(DownloadCompleteReceiver.KEY_EXPECTED_SHA256, "") ?: ""
            if (savedId > 0L) {
                val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                manager.query(DownloadManager.Query().setFilterById(savedId)).use { cursor ->
                    if (cursor.moveToFirst()) {
                        val state = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                        if (state == DownloadManager.STATUS_RUNNING || state == DownloadManager.STATUS_PENDING || state == DownloadManager.STATUS_PAUSED) {
                            activeDownloadId = savedId
                            showDownloadCard("Unduhan sudah berjalan. Tidak perlu menekan download lagi.")
                            updateButton.isEnabled = false
                            scheduleDownloadPoll()
                            return
                        }
                        if (state == DownloadManager.STATUS_SUCCESSFUL && savedHash.equals(expectedSha256, true)) {
                            activeDownloadId = savedId
                            verifyDownloadedApk()
                            return
                        }
                    }
                }
                prefs.edit().remove(DownloadCompleteReceiver.KEY_DOWNLOAD_ID).apply()
            }
            val request = DownloadManager.Request(Uri.parse(apkUrl))
                .setTitle("AI-SLOT update")
                .setDescription("Mengunduh APK pembaruan...")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, "ai-slot-update.apk")
            val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            activeDownloadId = manager.enqueue(request)
            prefs.edit().putLong(DownloadCompleteReceiver.KEY_DOWNLOAD_ID, activeDownloadId).putString(DownloadCompleteReceiver.KEY_EXPECTED_SHA256, expectedSha256.lowercase()).apply()
            installReady = false
            installButton.visibility = View.GONE
            updateButton.isEnabled = false
            downloadProgressBar.isIndeterminate = true
            downloadProgressBar.progress = 0
            showDownloadCard("Menghubungkan ke server dan memulai unduhan...")
            statusView.text = "Unduhan pembaruan sedang berjalan."
            scheduleDownloadPoll()
        } catch (error: Exception) {
            updateButton.isEnabled = true
            statusView.text = "Gagal memulai unduhan: " + error.message
        }
    }

    private fun showDownloadCard(message: String) {
        downloadCard.visibility = View.VISIBLE
        downloadStatusView.text = message
    }

    private fun scheduleDownloadPoll() {
        downloadHandler.removeCallbacks(downloadPoll)
        downloadHandler.post(downloadPoll)
    }

    private fun refreshDownloadProgress() {
        if (activeDownloadId <= 0L || isFinishing) return
        val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        manager.query(DownloadManager.Query().setFilterById(activeDownloadId)).use { cursor ->
            if (!cursor.moveToFirst()) {
                downloadHandler.postDelayed(downloadPoll, 1000)
                return
            }
            val state = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            val downloaded = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
            val total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
            when (state) {
                DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED -> {
                    if (total > 0L) {
                        val percent = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                        downloadProgressBar.isIndeterminate = false
                        downloadProgressBar.progress = percent
                        downloadStatusView.text = "MENGUNDUH UPDATE  •  $percent%\n" + formatBytes(downloaded) + " / " + formatBytes(total)
                    } else {
                        downloadProgressBar.isIndeterminate = true
                        downloadStatusView.text = "MENGUNDUH UPDATE  •  " + formatBytes(downloaded) + "\nMenunggu informasi ukuran file..."
                    }
                    downloadHandler.postDelayed(downloadPoll, 700)
                }
                DownloadManager.STATUS_SUCCESSFUL -> verifyDownloadedApk()
                DownloadManager.STATUS_FAILED -> {
                    val reason = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                    downloadHandler.removeCallbacks(downloadPoll)
                    getSharedPreferences(DownloadCompleteReceiver.PREFS, MODE_PRIVATE).edit()
                        .remove(DownloadCompleteReceiver.KEY_DOWNLOAD_ID)
            .remove(DownloadCompleteReceiver.KEY_EXPECTED_SHA256).apply()
                    activeDownloadId = -1L
                    updateButton.isEnabled = true
                    downloadProgressBar.isIndeterminate = false
                    downloadProgressBar.progress = 0
                    downloadStatusView.text = "UNDUHAN GAGAL (kode " + reason + "). Tekan download untuk mencoba lagi."
                    statusView.text = "Unduhan gagal. Periksa koneksi internet lalu coba lagi."
                }
            }
        }
    }

    private fun verifyDownloadedApk() {
        downloadHandler.removeCallbacks(downloadPoll)
        downloadStatusView.text = "Memverifikasi SHA-256 APK..."
        Thread {
            var actual = ""
            try {
                val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                android.os.ParcelFileDescriptor.AutoCloseInputStream(manager.openDownloadedFile(activeDownloadId)).use { input ->
                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                    val buffer = ByteArray(65536)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        digest.update(buffer, 0, count)
                    }
                    actual = digest.digest().joinToString("") { "%02x".format(it) }
                }
            } catch (_: Exception) { }
            runOnUiThread {
                val prefs = getSharedPreferences(DownloadCompleteReceiver.PREFS, MODE_PRIVATE)
                val expected = prefs.getString(DownloadCompleteReceiver.KEY_EXPECTED_SHA256, "") ?: ""
                if (expected.matches(Regex("[a-fA-F0-9]{64}")) && actual.equals(expected, true)) {
                    showInstallReady()
                    downloadStatusView.text = "SHA-256 cocok. APK lolos pemeriksaan integritas."
                } else {
                    installReady = false
                    installButton.visibility = View.GONE
                    updateButton.isEnabled = true
                    prefs.edit().remove(DownloadCompleteReceiver.KEY_DOWNLOAD_ID).remove(DownloadCompleteReceiver.KEY_EXPECTED_SHA256).apply()
                    activeDownloadId = -1L
                    downloadStatusView.text = "VERIFIKASI GAGAL. APK diblokir."
                    statusView.text = "Checksum APK tidak cocok. Pemasangan dibatalkan."
                }
            }
        }.start()
    }
    private fun showInstallReady() {
        downloadHandler.removeCallbacks(downloadPoll)
        installReady = true
        downloadProgressBar.isIndeterminate = false
        downloadProgressBar.progress = 100
        downloadStatusView.text = "UNDUHAN SELESAI  •  100%\nAPK siap dipasang."
        installButton.visibility = View.VISIBLE
        updateButton.isEnabled = true
        updateButton.text = "INSTALL UPDATE"
        statusView.text = "Update berhasil diunduh. Tekan INSTALL UPDATE."
    }

    private fun installDownloadedUpdate() {
        if (activeDownloadId <= 0L || !installReady) { statusView.text = "Pemasangan diblokir: APK belum lolos verifikasi."; return }
        val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val apkUri = manager.getUriForDownloadedFile(activeDownloadId)
        if (apkUri == null) {
            downloadStatusView.text = "File APK belum tersedia. Coba unduh ulang."
            return
        }
        getSharedPreferences(DownloadCompleteReceiver.PREFS, MODE_PRIVATE).edit()
            .remove(DownloadCompleteReceiver.KEY_DOWNLOAD_ID).apply()
        try {
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(installIntent)
        } catch (error: Exception) {
            statusView.text = "Tidak dapat membuka pemasang APK: " + error.message
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
        return String.format(java.util.Locale.US, "%.1f MB", kb / 1024.0)
    }

    override fun onResume() {
        super.onResume()
        if (::overlayStatusView.isInitialized) {
            overlayStatusView.text = if (Settings.canDrawOverlays(this)) {
                "Izin overlay: aktif"
            } else {
                "Izin overlay: belum diberikan"
            }
        }
    }

    private fun buildScreen() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 22, 14, 26)
            setBackgroundColor(Color.rgb(10, 14, 19))
        }
        page.addView(TextView(this).apply {
            text = "AI-SLOT"
            textSize = 32f
            setTextColor(Color.rgb(0, 235, 150))
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
        })
        page.addView(TextView(this).apply {
            text = "PREMIUM GAME OBSERVER"
            textSize = 11f
            letterSpacing = 0.18f
            setTextColor(Color.rgb(151, 171, 181))
            gravity = Gravity.CENTER
            setPadding(0, 5, 0, 24)
        })

        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(17, 15, 17, 15)
            background = GradientDrawable().apply {
                setColor(Color.rgb(22, 29, 36))
                cornerRadius = 18f
                setStroke(1, Color.rgb(0, 110, 80))
            }
        }
        statusCard.addView(TextView(this).apply {
            text = "SYSTEM STATUS"
            textSize = 10f
            setTextColor(Color.rgb(0, 220, 145))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        overlayStatusView = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 9, 0, 0)
        }
        statusCard.addView(overlayStatusView)
        page.addView(statusCard)

        page.addView(sectionLabel("FLOATING CONTROL"))
        addButtonGrid(page, listOf(
            premiumButton("IZIN FLOATING") { requestOverlayPermission() },
            premiumButton("JALANKAN PANEL") { startFloatingPanel() },
            premiumButton("STOP PANEL", muted = true) {
                stopService(Intent(this@MainActivity, FloatingOverlayService::class.java))
                statusView.text = "Floating panel dihentikan."
            }
        ))

        page.addView(sectionLabel("SCREEN RECOGNITION"))
        addButtonGrid(page, listOf(
            premiumButton("MULAI OCR") { requestScreenCapture() },
            premiumButton("STOP OCR", muted = true) {
                val stopIntent = Intent(this@MainActivity, ScreenCaptureService::class.java)
                    .setAction(ScreenCaptureService.ACTION_STOP)
                startService(stopIntent)
                statusView.text = "Perintah menghentikan OCR telah dikirim."
            }
        ))

        statusView = TextView(this).apply {
            text = "Versi ${BuildConfig.VERSION_NAME}  •  Siap digunakan"
            textSize = 12f
            setTextColor(Color.rgb(190, 204, 211))
            gravity = Gravity.CENTER
            setPadding(8, 15, 8, 15)
        }
        page.addView(statusView)
        downloadCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 12, 14, 12)
            background = GradientDrawable().apply {
                setColor(Color.rgb(22, 31, 38))
                cornerRadius = 14f
                setStroke(1, Color.rgb(0, 190, 125))
            }
            visibility = View.GONE
        }
        downloadStatusView = TextView(this).apply {
            text = "Menyiapkan unduhan..."
            textSize = 12f
            setTextColor(Color.WHITE)
        }
        downloadProgressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            isIndeterminate = true
        }
        installButton = premiumButton("INSTALL UPDATE") { installDownloadedUpdate() }.apply {
            visibility = View.GONE
        }
        downloadCard.addView(downloadStatusView)
        downloadCard.addView(downloadProgressBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, (8 * resources.displayMetrics.density).toInt()
        ).apply { topMargin = (10 * resources.displayMetrics.density).toInt() })
        downloadCard.addView(installButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, (48 * resources.displayMetrics.density).toInt()
        ).apply { topMargin = (8 * resources.displayMetrics.density).toInt() })
        page.addView(downloadCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(4, 8, 4, 8) })

        updateButton = premiumButton("DOWNLOAD & INSTALL UPDATE") {
            val update = updateButton.tag as? Pair<*, *>
            if (installReady) installDownloadedUpdate()
            else if (update != null) downloadUpdate(update.first as String, update.second as String)
        }.apply { visibility = View.GONE }
        addButtonGrid(page, listOf(
            updateButton,
            premiumButton("PERIKSA UPDATE") { checkForUpdate() }
        ))

        page.addView(TextView(this).apply {
            text = "OCR lokal mendeteksi teks WIN/LOSE setelah izin Android. Hasil otomatis perlu diverifikasi; analisis statistik bukan jaminan prediksi."
            textSize = 10f
            setTextColor(Color.rgb(122, 140, 150))
            gravity = Gravity.CENTER
            setPadding(12, 18, 12, 8)
        })

        val scroll = ScrollView(this).apply {
            setFillViewport(true)
            setBackgroundColor(Color.rgb(10, 14, 19))
            val density = resources.displayMetrics.density
            val maxContentWidth = (420 * density).toInt()
            val screenWidth = resources.displayMetrics.widthPixels
            val sideSpace = (24 * density).toInt()
            val contentWidth = minOf(maxContentWidth, screenWidth - sideSpace)
            addView(page, FrameLayout.LayoutParams(
                contentWidth,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL
            ))
        }
        setContentView(scroll)
        overlayStatusView.text = if (Settings.canDrawOverlays(this)) {
            "●  Overlay permission: ACTIVE"
        } else {
            "○  Overlay permission: NOT GRANTED"
        }
    }

    private fun sectionLabel(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 10f
        setTextColor(Color.rgb(0, 220, 145))
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        setPadding(3, 22, 3, 8)
    }

    private fun addButtonGrid(parent: LinearLayout, buttons: List<Button>) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        buttons.forEach { button ->
            row.addView(button, LinearLayout.LayoutParams(
                0, (76 * resources.displayMetrics.density).toInt(), 1f
            ).apply {
                setMargins(4, 4, 4, 4)
            })
        }
        repeat((3 - buttons.size).coerceAtLeast(0)) {
            row.addView(View(this), LinearLayout.LayoutParams(
                0, 1, 1f
            ).apply {
                setMargins(4, 0, 4, 0)
            })
        }
        parent.addView(row, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
    }

    private fun premiumButton(label: String, muted: Boolean = false, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 9f
            maxLines = 3
            gravity = Gravity.CENTER
            isAllCaps = false
            minWidth = 0
            minHeight = 0
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(if (muted) Color.rgb(35, 43, 51) else Color.rgb(0, 105, 75))
                cornerRadius = 13f
                setStroke(1, if (muted) Color.rgb(65, 78, 88) else Color.rgb(0, 190, 125))
            }
            setPadding(5, 5, 5, 5)
            setOnClickListener { action() }
        }

    private fun requestOverlayPermission() {
        if (Settings.canDrawOverlays(this)) {
            overlayStatusView.text = "Izin overlay sudah aktif."
            return
        }
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun startFloatingPanel() {
        if (!Settings.canDrawOverlays(this)) {
            statusView.text = "Berikan izin floating terlebih dahulu."
            requestOverlayPermission()
            return
        }
        val serviceIntent = Intent(this, FloatingOverlayService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
        statusView.text = "Perintah menjalankan floating panel telah dikirim."
    }

    private fun requestScreenCapture() {
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), REQUEST_SCREEN_CAPTURE)
    }

    @Deprecated("Use the Android screen-capture consent flow; this callback supports the current minSdk.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_SCREEN_CAPTURE) return
        if (resultCode != RESULT_OK || data == null) {
            statusView.text = "Izin berbagi layar dibatalkan. OCR tidak dijalankan."
            return
        }
        val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
            putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
            putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(serviceIntent)
        } else {
            startService(serviceIntent)
        }
        statusView.text = "Persetujuan diterima. Memulai OCR lokal..."
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4102)
        }
    }

    private fun checkForUpdate() {
        statusView.text = "Memeriksa versi terbaru..."
        updateButton.visibility = View.GONE
        updateButton.tag = null
        Thread {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL("https://api.github.com/repos/sugionoofficial/AI-SLOT/releases/latest").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10000
                    readTimeout = 10000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "AI-SLOT-Android")
                }
                if (connection.responseCode != 200) {
                    throw IllegalStateException("Belum ada rilis publik atau server tidak merespons.")
                }
                val release = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                val latest = release.optString("tag_name", "").removePrefix("v")
                val current = BuildConfig.VERSION_NAME
                val newer = compareVersions(latest, current) > 0
                val assets = release.optJSONArray("assets")
                var apkUrl = ""
                var checksumUrl = ""
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val assetName = asset.optString("name")
                        if (assetName.equals("app-release.apk", true)) apkUrl = asset.optString("browser_download_url")
                        if (assetName.equals("app-release.apk.sha256", true)) checksumUrl = asset.optString("browser_download_url")
                    }
                }
                val expectedSha256 = fetchSha256(checksumUrl)
                runOnUiThread {
                    if (newer && apkUrl.isNotBlank() && expectedSha256.isNotBlank()) {
                        statusView.text = "Versi baru tersedia: $latest"
                        updateButton.tag = Pair(apkUrl, expectedSha256)
                        updateButton.text = "DOWNLOAD & INSTALL v$latest"
                        updateButton.isEnabled = true
                        updateButton.visibility = View.VISIBLE
                    } else if (newer) {
                        statusView.text = "Update diblokir: APK atau checksum SHA-256 tidak ditemukan pada rilis."
                        updateButton.visibility = View.GONE
                    } else {
                        statusView.text = "Aplikasi sudah terbaru ($current)."
                        updateButton.visibility = View.GONE
                    }
                }
            } catch (error: Exception) {
                runOnUiThread {
                    statusView.text = "Pemeriksaan gagal: ${error.message ?: "kesalahan jaringan"}"
                }
            } finally {
                connection?.disconnect()
            }
        }.start()
    }

    private fun fetchSha256(checksumUrl: String): String {
        if (checksumUrl.isBlank()) return ""
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(checksumUrl).openConnection() as HttpURLConnection
            conn.connectTimeout = 15000
            conn.readTimeout = 15000
            if (conn.responseCode != 200) return ""
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            Regex("[a-fA-F0-9]{64}").find(body)?.value?.lowercase() ?: ""
        } catch (_: Exception) { "" } finally { conn?.disconnect() }
    }

    private fun compareVersions(first: String, second: String): Int {
        val a = first.split(".").map { it.toIntOrNull() ?: 0 }
        val b = second.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    companion object {
        const val EXTRA_DOWNLOAD_URL = "com.sugionoofficial.aislot.EXTRA_DOWNLOAD_URL"
        const val EXTRA_INSTALL_URI = "com.sugionoofficial.aislot.EXTRA_INSTALL_URI"
        const val EXTRA_SHA256 = "com.sugionoofficial.aislot.EXTRA_SHA256"
        private const val REQUEST_SCREEN_CAPTURE = 4103
    }
}
