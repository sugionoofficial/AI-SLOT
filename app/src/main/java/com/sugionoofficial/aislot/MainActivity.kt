package com.sugionoofficial.aislot

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {
    private lateinit var statusView: TextView
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(32, 40, 32, 40) }
        root.addView(TextView(this).apply { text = "AI-SLOT"; textSize = 30f; gravity = Gravity.CENTER })
        root.addView(TextView(this).apply { text = "FLOATING GAME OBSERVER"; textSize = 14f; gravity = Gravity.CENTER; setPadding(0, 8, 0, 28) })
        statusView = TextView(this).apply { text = "Versi 1.0.0\\nStatus: fondasi aplikasi siap."; textSize = 16f; gravity = Gravity.CENTER; setPadding(0, 12, 0, 24) }
        root.addView(statusView)
        root.addView(Button(this).apply { text = "Periksa Pembaruan"; setOnClickListener { checkForUpdate() } })
        root.addView(TextView(this).apply { text = "Analisis hanya berdasarkan informasi yang terlihat dan diizinkan pengguna. Statistik bukan jaminan hasil putaran berikutnya."; textSize = 12f; gravity = Gravity.CENTER; setPadding(0, 24, 0, 0) })
        setContentView(root)
    }
    private fun checkForUpdate() {
        statusView.text = "Memeriksa versi terbaru..."
        Thread {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL("https://api.github.com/repos/sugionoofficial/AI-SLOT/releases/latest").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"; connectTimeout = 10000; readTimeout = 10000
                    setRequestProperty("Accept", "application/vnd.github+json"); setRequestProperty("User-Agent", "AI-SLOT-Android")
                }
                if (connection.responseCode != 200) throw IllegalStateException("Belum ada rilis publik atau server tidak merespons.")
                val release = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                val latest = release.optString("tag_name", "").removePrefix("v")
                val current = BuildConfig.VERSION_NAME
                val url = release.optString("html_url")
                val newer = compareVersions(latest, current) > 0
                runOnUiThread { statusView.text = if (newer) "Versi baru tersedia: " + latest + "\\n" + url else "Aplikasi sudah terbaru (" + latest + ")." }
            } catch (error: Exception) {
                runOnUiThread { statusView.text = "Pemeriksaan gagal: " + (error.message ?: "kesalahan jaringan") }
            } finally { connection?.disconnect() }
        }.start()
    }
    private fun compareVersions(first: String, second: String): Int {
        val a = first.split(".").map { it.toIntOrNull() ?: 0 }
        val b = second.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }
}
