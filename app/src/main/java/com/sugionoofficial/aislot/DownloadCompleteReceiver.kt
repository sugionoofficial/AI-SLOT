package com.sugionoofficial.aislot

import android.app.DownloadManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat

class DownloadCompleteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val expectedId = prefs.getLong(KEY_DOWNLOAD_ID, -1L)
        val downloadId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
        if (downloadId != expectedId || expectedId < 0) return
        val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val query = DownloadManager.Query().setFilterById(downloadId)
        val cursor: Cursor = manager.query(query)
        cursor.use {
            if (!it.moveToFirst()) return
            val status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            if (status != DownloadManager.STATUS_SUCCESSFUL) {
                prefs.edit().remove(KEY_DOWNLOAD_ID).remove(KEY_EXPECTED_SHA256).apply()
                return
            }
        }
        val expected = prefs.getString(KEY_EXPECTED_SHA256, "") ?: ""
        val actual = try {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(manager.openDownloadedFile(downloadId)).use { input ->
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(65536)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            }
        } catch (_: Exception) { "" }
        if (!expected.matches(Regex("[a-fA-F0-9]{64}")) || !actual.equals(expected, true)) {
            prefs.edit().remove(KEY_DOWNLOAD_ID).remove(KEY_EXPECTED_SHA256).apply()
            return
        }
        val apkUri: Uri = manager.getUriForDownloadedFile(downloadId) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Pemasangan AI-SLOT", NotificationManager.IMPORTANCE_HIGH))
        }
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_INSTALL_URI, apkUri.toString())
        }
        val pending = PendingIntent.getActivity(context, 7202, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("APK AI-SLOT selesai diunduh")
            .setContentText("Ketuk untuk membuka pemasang dan menyetujui update.")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(7202, notification)
        prefs.edit().remove(KEY_DOWNLOAD_ID).apply()
    }

    companion object {
        const val PREFS = "ai_slot_downloads"
        const val KEY_DOWNLOAD_ID = "download_id"
        const val KEY_EXPECTED_SHA256 = "expected_sha256"
        private const val CHANNEL = "ai_slot_install"
    }
}
