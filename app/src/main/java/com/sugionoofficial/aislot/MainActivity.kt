package com.sugionoofficial.aislot

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {
    private lateinit var statusView: TextView
    private lateinit var overlayStatusView: TextView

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
            downloadUpdate(apkUrl)
            intent?.removeExtra(EXTRA_DOWNLOAD_URL)
        }
    }

    private fun downloadUpdate(apkUrl: String) {
        try {
            val request = DownloadManager.Request(Uri.parse(apkUrl))
                .setTitle("AI-SLOT update")
                .setDescription("Mengunduh APK pembaruan...")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, "ai-slot-update.apk")
            val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val id = manager.enqueue(request)
            getSharedPreferences(DownloadCompleteReceiver.PREFS, MODE_PRIVATE).edit()
                .putLong(DownloadCompleteReceiver.KEY_DOWNLOAD_ID, id).apply()
            statusView.text = "APK update sedang diunduh. Tunggu notifikasi unduhan selesai."
        } catch (error: Exception) {
            statusView.text = "Gagal memulai unduhan: ${error.message}"
        }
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
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 36, 32, 36)
        }

        root.addView(TextView(this).apply {
            text = "AI-SLOT"
            textSize = 30f
            gravity = Gravity.CENTER
        })
        root.addView(TextView(this).apply {
            text = "FLOATING GAME OBSERVER"
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 24)
        })

        overlayStatusView = TextView(this).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 12)
        }
        root.addView(overlayStatusView)

        root.addView(Button(this).apply {
            text = "1. Aktifkan Izin Floating"
            setOnClickListener { requestOverlayPermission() }
        })
        root.addView(Button(this).apply {
            text = "2. Jalankan Floating Panel"
            setOnClickListener { startFloatingPanel() }
        })
        root.addView(Button(this).apply {
            text = "Hentikan Floating Panel"
            setOnClickListener {
                stopService(Intent(this@MainActivity, FloatingOverlayService::class.java))
                statusView.text = "Floating panel dihentikan."
            }
        })
        root.addView(Button(this).apply {
            text = "3. Mulai OCR (Izin Berbagi Layar)"
            setOnClickListener { requestScreenCapture() }
        })
        root.addView(Button(this).apply {
            text = "Hentikan OCR"
            setOnClickListener {
                val stopIntent = Intent(this@MainActivity, ScreenCaptureService::class.java)
                    .setAction(ScreenCaptureService.ACTION_STOP)
                startService(stopIntent)
                statusView.text = "Perintah menghentikan OCR telah dikirim."
            }
        })

        statusView = TextView(this).apply {
            text = "Versi ${BuildConfig.VERSION_NAME}\nStatus: floating dan OCR lokal siap diuji."
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 18, 0, 18)
        }
        root.addView(statusView)

        root.addView(Button(this).apply {
            text = "Periksa Pembaruan"
            setOnClickListener { checkForUpdate() }
        })

        root.addView(TextView(this).apply {
            text = "OCR hanya berjalan setelah persetujuan berbagi layar dari Android. Teks yang dikenali diproses di perangkat dan tidak menjamin prediksi hasil game."
            textSize = 12f
            gravity = Gravity.CENTER
            setPadding(0, 22, 0, 0)
        })
        setContentView(root)
        overlayStatusView.text = if (Settings.canDrawOverlays(this)) {
            "Izin overlay: aktif"
        } else {
            "Izin overlay: belum diberikan"
        }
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
                val url = release.optString("html_url")
                val newer = compareVersions(latest, current) > 0
                runOnUiThread {
                    statusView.text = if (newer) {
                        "Versi baru tersedia: $latest\n$url"
                    } else {
                        "Aplikasi sudah terbaru ($latest)."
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
        private const val REQUEST_SCREEN_CAPTURE = 4103
    }
}
