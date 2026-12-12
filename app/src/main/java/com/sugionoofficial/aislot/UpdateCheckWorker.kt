package com.sugionoofficial.aislot

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

object UpdateScheduler {
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<UpdateCheckWorker>(12, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "ai-slot-release-check", ExistingPeriodicWorkPolicy.KEEP, request
        )
        val once = androidx.work.OneTimeWorkRequestBuilder<UpdateCheckWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueue(once)
    }
}

class UpdateCheckWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(RELEASE_API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "AI-SLOT-Android")
            }
            if (connection.responseCode != 200) return Result.retry()
            val release = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            if (release.optBoolean("draft", true) || release.optBoolean("prerelease", true)) return Result.success()
            val latest = release.optString("tag_name").removePrefix("v")
            if (compareVersions(latest, BuildConfig.VERSION_NAME) <= 0) return Result.success()
            val apk = release.optJSONArray("assets") ?: return Result.success()
            var downloadUrl = ""
            for (i in 0 until apk.length()) {
                val asset = apk.optJSONObject(i) ?: continue
                if (asset.optString("name").endsWith(".apk", true)) {
                    downloadUrl = asset.optString("browser_download_url")
                    break
                }
            }
            if (downloadUrl.isBlank()) return Result.success()
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(applicationContext, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return Result.success()
            val prefs = applicationContext.getSharedPreferences("ai_slot_updates", Context.MODE_PRIVATE)
            if (prefs.getString("last_notified_tag", "") == latest) return Result.success()
            showUpdateNotification(latest, downloadUrl)
            prefs.edit().putString("last_notified_tag", latest).apply()
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        } finally {
            connection?.disconnect()
        }
    }

    private fun showUpdateNotification(version: String, apkUrl: String) {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Pembaruan AI-SLOT", NotificationManager.IMPORTANCE_HIGH))
        }
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_DOWNLOAD_URL, apkUrl)
        }
        val pending = PendingIntent.getActivity(applicationContext, version.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Update AI-SLOT tersedia")
            .setContentText("Versi $version tersedia. Ketuk untuk mengunduh dan memasang.")
            .setStyle(NotificationCompat.BigTextStyle().bigText("Versi $version tersedia. Ketuk notifikasi untuk mengunduh APK, lalu setujui pemasangan Android."))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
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
        private const val RELEASE_API = "https://api.github.com/repos/sugionoofficial/AI-SLOT/releases/latest"
        private const val CHANNEL = "ai_slot_updates"
        private const val NOTIFICATION_ID = 7201
    }
}
