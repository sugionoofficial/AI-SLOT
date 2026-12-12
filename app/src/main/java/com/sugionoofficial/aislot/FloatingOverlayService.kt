package com.sugionoofficial.aislot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.content.Context
import android.content.BroadcastReceiver
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.util.TypedValue

class FloatingOverlayService : Service() {
    private var windowManager: WindowManager? = null
    private var overlayView: View? = null
    private lateinit var summaryView: TextView
    private val preferences by lazy { getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private var receiverRegistered = false
    private val ocrReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshSummary()
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startAsForegroundService()
        val filter = IntentFilter(ScreenCaptureService.ACTION_OCR_UPDATED)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(ocrReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(ocrReceiver, filter)
        }
        receiverRegistered = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (overlayView == null) showOverlay()
        refreshSummary()
        return START_STICKY
    }

    private fun startAsForegroundService() {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("AI-SLOT Floating aktif")
                .setContentText("Panel statistik sesi berjalan. Ketuk untuk membuka aplikasi.")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentIntent(openApp)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("AI-SLOT Floating aktif")
                .setContentText("Panel statistik sesi berjalan.")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentIntent(openApp)
                .setOngoing(true)
                .build()
        }
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "AI-SLOT Floating", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun showOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.rgb(25, 29, 38))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.rgb(76, 175, 80))
            }
        }

        val heading = TextView(this).apply {
            text = "AI-SLOT  •  FLOATING"
            setTextColor(Color.rgb(129, 235, 143))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        panel.addView(heading)

        summaryView = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(8), 0, dp(10))
        }
        panel.addView(summaryView)

        val recordRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        recordRow.addView(actionButton("WIN +1", Color.rgb(35, 125, 72)) { addResult(true) }, weightedParams())
        recordRow.addView(actionButton("LOSS +1", Color.rgb(160, 55, 55)) { addResult(false) }, weightedParams())
        panel.addView(recordRow)

        val controlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        controlRow.addView(actionButton("RESET", Color.rgb(75, 82, 96)) { resetResults() }, weightedParams())
        controlRow.addView(actionButton("TUTUP", Color.rgb(75, 82, 96)) { stopSelf() }, weightedParams())
        panel.addView(controlRow)

        overlayView = panel
        val params = WindowManager.LayoutParams(
            dp(270),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(12)
            y = dp(120)
        }
        windowManager?.addView(panel, params)
    }

    private fun actionButton(label: String, color: Int, action: () -> Unit): Button {
        return Button(this).apply {
            text = label
            textSize = 10f
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(8).toFloat()
            }
            setOnClickListener { action() }
        }
    }

    private fun weightedParams() = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
        setMargins(dp(3), dp(4), dp(3), dp(4))
    }

    private fun addResult(isWin: Boolean) {
        val key = if (isWin) KEY_WINS else KEY_LOSSES
        preferences.edit().putInt(key, preferences.getInt(key, 0) + 1).apply()
        refreshSummary()
    }

    private fun resetResults() {
        preferences.edit().putInt(KEY_WINS, 0).putInt(KEY_LOSSES, 0).apply()
        refreshSummary()
    }

    private fun refreshSummary() {
        if (!::summaryView.isInitialized) return
        val wins = preferences.getInt(KEY_WINS, 0)
        val losses = preferences.getInt(KEY_LOSSES, 0)
        val total = wins + losses
        val rate = if (total == 0) 0.0 else wins * 100.0 / total
        val ocrStatus = preferences.getString(ScreenCaptureService.KEY_OCR_STATUS, "OCR belum dijalankan") ?: "OCR belum dijalankan"
        val ocrText = preferences.getString(ScreenCaptureService.KEY_OCR_TEXT, "").orEmpty()
        val visibleText = if (ocrText.isBlank()) "Belum ada teks terbaca" else ocrText.take(220)
        summaryView.text = "Catatan manual sesi\\nWIN: $wins   LOSS: $losses\\nTotal: $total   Rasio WIN: %.1f%%\\n\\n$ocrStatus\\nTeks layar: $visibleText".format(rate)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        overlayView?.let { view ->
            try { windowManager?.removeView(view) } catch (_: Exception) { }
        }
        overlayView = null
        if (receiverRegistered) {
            try { unregisterReceiver(ocrReceiver) } catch (_: Exception) { }
            receiverRegistered = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE) else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP = "com.sugionoofficial.aislot.STOP_FLOATING"
        private const val PREFS_NAME = "ai_slot_session"
        private const val KEY_WINS = "wins"
        private const val KEY_LOSSES = "losses"
        private const val CHANNEL_ID = "ai_slot_floating"
        private const val NOTIFICATION_ID = 4101
    }
}
