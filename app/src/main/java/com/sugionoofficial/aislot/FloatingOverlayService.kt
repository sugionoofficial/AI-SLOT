package com.sugionoofficial.aislot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.AlertDialog
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.util.TypedValue
import android.util.Log
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

class FloatingOverlayService : Service() {
    private var windowManager: WindowManager? = null
    private var overlayView: LinearLayout? = null
    private lateinit var summaryView: TextView
    private lateinit var profileButton: Button
    private var activeGameId: String = DEFAULT_GAME_ID
    private var minimizeButton: Button? = null
    private var headerTitle: TextView? = null
    private lateinit var bodyView: LinearLayout
    private lateinit var params: WindowManager.LayoutParams
    private val preferences by lazy { getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private var receiverRegistered = false
    private var minimized = false
    private var startX = 0
    private var startY = 0
    private var touchX = 0f
    private var touchY = 0f
    private var moved = false

    private var candidateOutcome: String? = null
    private var candidateFrames = 0
    private var neutralFrames = 0
    private var eventLatched = false

    private val ocrReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            processOcrText()
            refreshSummary()
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startAsForegroundService()
        val filter = IntentFilter(ScreenCaptureService.ACTION_OCR_UPDATED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(ocrReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else {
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
        activeGameId = preferences.getString(KEY_ACTIVE_GAME, DEFAULT_GAME_ID) ?: DEFAULT_GAME_ID
        if (overlayView == null) showOverlay()
        refreshSummary()
        return START_STICKY
    }

    private fun startAsForegroundService() {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("AI-SLOT Intelligence aktif")
            .setContentText("Analisis OCR dan statistik lokal berjalan.")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentIntent(openApp)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIFICATION_ID, notification)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "AI-SLOT Floating", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun showOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val accent = Color.rgb(0, 235, 150)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(11), dp(13), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.rgb(17, 21, 27))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.rgb(0, 150, 105))
            }
            elevation = dp(12).toFloat()
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "AI-SLOT  /  INTELLIGENCE"
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(dp(2), dp(8), dp(2), dp(8))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        headerTitle = title
        header.addView(title, LinearLayout.LayoutParams(0, dp(42), 1f))
        val toggle = actionButton("—", Color.rgb(45, 58, 65)) { setMinimized(!minimized) }.apply {
            minWidth = dp(48)
            minHeight = dp(40)
            isClickable = true
        }
        minimizeButton = toggle
        header.addView(toggle, LinearLayout.LayoutParams(dp(48), dp(40)))
        panel.addView(header)
        installDrag(title)

        bodyView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        profileButton = actionButton("GAME: DEFAULT", Color.rgb(31, 75, 67)) { showGameProfiles() }
        bodyView.addView(profileButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38)).apply { bottomMargin = dp(5) })

        summaryView = TextView(this).apply {
            setTextColor(Color.rgb(235, 242, 246))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(2), dp(7), dp(2), dp(10))
        }
        bodyView.addView(summaryView)

        val recordRow = horizontalRow()
        recordRow.addView(actionButton("WIN +1", Color.rgb(0, 125, 83)) { addResult("WIN", "MANUAL") }, weightedParams())
        recordRow.addView(actionButton("LOSS +1", Color.rgb(150, 54, 63)) { addResult("LOSS", "MANUAL") }, weightedParams())
        bodyView.addView(recordRow)

        val toolsRow = horizontalRow()
        toolsRow.addView(actionButton("RESET", Color.rgb(48, 58, 69)) { resetResults() }, weightedParams())
        toolsRow.addView(actionButton("−", Color.rgb(48, 58, 69)) { resizePanel(-20) }, weightedParams())
        toolsRow.addView(actionButton("+", Color.rgb(48, 58, 69)) { resizePanel(20) }, weightedParams())
        toolsRow.addView(actionButton("TUTUP", Color.rgb(48, 58, 69)) { stopSelf() }, weightedParams())
        bodyView.addView(toolsRow)

        val opacityLabel = TextView(this).apply {
            text = "TRANSPARANSI"
            setTextColor(Color.rgb(158, 174, 184))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            setPadding(dp(3), dp(9), 0, 0)
        }
        bodyView.addView(opacityLabel)
        val opacity = SeekBar(this).apply {
            max = 70
            progress = (preferences.getFloat(KEY_OPACITY, 0.92f).coerceIn(0.45f, 1f) * 100).toInt() - 45
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val alpha = (45 + progress).coerceIn(45, 100) / 100f
                    preferences.edit().putFloat(KEY_OPACITY, alpha).apply()
                    overlayView?.alpha = alpha
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        bodyView.addView(opacity)
        panel.addView(bodyView)

        overlayView = panel
        val savedWidth = preferences.getInt(KEY_WIDTH, dp(300))
        params = WindowManager.LayoutParams(
            savedWidth, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = preferences.getInt(KEY_X, dp(12))
            y = preferences.getInt(KEY_Y, dp(120))
        }
        panel.alpha = preferences.getFloat(KEY_OPACITY, 0.92f).coerceIn(0.45f, 1f)
        windowManager?.addView(panel, params)
    }

    private fun setMinimized(value: Boolean) {
        if (minimized == value) return
        minimized = value
        bodyView.visibility = if (value) View.GONE else View.VISIBLE
        minimizeButton?.text = if (value) "＋" else "—"
        headerTitle?.text = if (value) "AI-SLOT" else "AI-SLOT  /  INTELLIGENCE"
        params.width = if (value) dp(158) else preferences.getInt(KEY_WIDTH, dp(300))
        overlayView?.let { view ->
            view.requestLayout()
            try { windowManager?.updateViewLayout(view, params) } catch (_: Exception) { }
        }
    }

    private fun installDrag(handle: View) {
        handle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > dp(3) || abs(dy) > dp(3)) moved = true
                    if (moved) {
                        params.x = (startX + dx).coerceAtLeast(0)
                        params.y = (startY + dy).toInt().coerceAtLeast(0)
                        windowManager?.updateViewLayout(overlayView, params)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) preferences.edit().putInt(KEY_X, params.x).putInt(KEY_Y, params.y).apply()
                    true
                }
                else -> false
            }
        }
    }

    private fun resizePanel(delta: Int) {
        val width = (params.width + delta).coerceIn(dp(230), dp(380))
        params.width = width
        preferences.edit().putInt(KEY_WIDTH, width).apply()
        windowManager?.updateViewLayout(overlayView, params)
    }

    private fun horizontalRow() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }

    private fun actionButton(label: String, color: Int, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 9f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(9).toFloat()
            }
            setPadding(dp(2), 0, dp(2), 0)
            setOnClickListener { action() }
        }

    private fun processOcrText() {
        val text = preferences.getString(ScreenCaptureService.KEY_OCR_TEXT, "").orEmpty()
        val textTime = preferences.getLong(ScreenCaptureService.KEY_OCR_TIME, 0L)
        if (text.isBlank() || textTime <= preferences.getLong(KEY_LAST_OCR_TIME, 0L)) return
        preferences.edit().putLong(KEY_LAST_OCR_TIME, textTime).apply()

        val detected = classifyOutcome(text)
        if (detected == null) {
            neutralFrames++
            candidateOutcome = null
            candidateFrames = 0
            if (neutralFrames >= 2) eventLatched = false
            return
        }

        neutralFrames = 0
        if (eventLatched) return
        if (candidateOutcome == detected) candidateFrames++ else {
            candidateOutcome = detected
            candidateFrames = 1
        }

        // OCR is sampled every ~1.5s; require two consecutive matching frames.
        if (candidateFrames >= 2) {
            addResult(detected, "OCR")
            eventLatched = true
            candidateFrames = 0
            candidateOutcome = null
        }
    }

    private fun classifyOutcome(raw: String): String? {
        val text = raw.uppercase(java.util.Locale.ROOT)
            .replace(Regex("[^A-Z0-9]+"), " ")
            .trim()
        if (text.isBlank()) return null

        // Koreksi salah-baca OCR yang umum pada huruf/angka di layar game.
        val tokens = text.split(Regex("\\s+")).map { token ->
            when (token) {
                "W1N", "WLN", "W|N" -> "WIN"
                "L0SE", "LO5E", "L05E", "L OSE" -> "LOSE"
                "L0SS", "LO5S", "L05S" -> "LOSS"
                "L0ST", "LO5T", "L05T" -> "LOST"
                else -> token
            }
        }
        val normalized = tokens.joinToString(" ")
        val lossPatterns = listOf(
            Regex("\\bYOU LOSE\\b"), Regex("\\bYOU LOST\\b"),
            Regex("\\bLOSE\\b"), Regex("\\bLOSS\\b"), Regex("\\bLOST\\b"),
            Regex("\\bGAME OVER\\b"), Regex("\\bTRY AGAIN\\b"),
            Regex("\\bBETTER LUCK NEXT TIME\\b"), Regex("\\bDEFEAT\\b"),
            Regex("\\bANDA KALAH\\b"), Regex("\\bKALAH\\b"),
            Regex("\\bPERMAINAN BERAKHIR\\b"), Regex("\\bKEMBALI COBA\\b")
        )
        val winPatterns = listOf(
            Regex("\\bYOU WIN\\b"), Regex("\\bYOU WON\\b"),
            Regex("\\bWIN\\b"), Regex("\\bBIG WIN\\b"), Regex("\\bMEGA WIN\\b"),
            Regex("\\bWINNER\\b"), Regex("\\bJACKPOT\\b"),
            Regex("\\bVICTORY\\b"), Regex("\\bANDA MENANG\\b"),
            Regex("\\bKEMENANGAN\\b"), Regex("\\bMENANG\\b")
        )
        val hasLoss = lossPatterns.any { it.containsMatchIn(normalized) }
        val hasWin = winPatterns.any { it.containsMatchIn(normalized) }
        return when {
            hasLoss && !hasWin -> "LOSS"
            hasWin && !hasLoss -> "WIN"
            else -> null
        }
    }

    private fun weightedParams() = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
        setMargins(dp(2), dp(4), dp(2), dp(3))
    }

    private fun addResult(outcome: String, source: String) {
        val wins = preferences.getInt(profileKey(KEY_WINS), 0) + if (outcome == "WIN") 1 else 0
        val losses = preferences.getInt(profileKey(KEY_LOSSES), 0) + if (outcome == "LOSS") 1 else 0
        val history = readHistory()
        history.put(JSONObject().apply {
            put("gameId", activeGameId)
            put("outcome", outcome)
            put("timestampMillis", System.currentTimeMillis())
            put("source", source)
        })
        while (history.length() > MAX_HISTORY) history.remove(0)
        preferences.edit()
            .putInt(profileKey(KEY_WINS), wins)
            .putInt(profileKey(KEY_LOSSES), losses)
            .putString(profileKey(KEY_HISTORY), history.toString())
            .putString(profileKey(KEY_LAST_DETECTION), "$outcome • $source")
            .apply()
        refreshSummary()
    }

    private fun readHistory(): JSONArray {
        return try {
            JSONArray(preferences.getString(profileKey(KEY_HISTORY), "[]") ?: "[]")
        } catch (_: Exception) {
            JSONArray()
        }
    }

    private fun resetResults() {
        preferences.edit()
            .putInt(profileKey(KEY_WINS), 0)
            .putInt(profileKey(KEY_LOSSES), 0)
            .putString(profileKey(KEY_HISTORY), "[]")
            .remove(profileKey(KEY_LAST_DETECTION))
            .apply()
        candidateOutcome = null
        candidateFrames = 0
        neutralFrames = 0
        eventLatched = false
        refreshSummary()
    }

    private fun refreshSummary() {
        if (!::summaryView.isInitialized) return
        val wins = preferences.getInt(profileKey(KEY_WINS), 0)
        val losses = preferences.getInt(profileKey(KEY_LOSSES), 0)
        val total = wins + losses
        val rate = if (total == 0) 0.0 else wins * 100.0 / total
        val ocrStatus = preferences.getString(ScreenCaptureService.KEY_OCR_STATUS, "OCR belum dijalankan") ?: "OCR belum dijalankan"
        val ocrText = preferences.getString(ScreenCaptureService.KEY_OCR_TEXT, "").orEmpty()
        val visibleText = if (ocrText.isBlank()) "Belum ada teks terbaca" else ocrText.take(100)
        val history = readHistory()
        val observations = mutableListOf<GameObservation>()
        for (index in 0 until history.length()) {
            val item = history.optJSONObject(index) ?: continue
            observations.add(
                GameObservation(
                    gameId = item.optString("gameId", DEFAULT_GAME_ID),
                    outcome = item.optString("outcome", ""),
                    timestampMillis = item.optLong("timestampMillis", 0L)
                )
            )
        }
        val report = UniversalIntelligenceEngine.analyze(activeGameId, observations.filter { it.gameId == activeGameId })
        val forecastText = report.forecastPercentages?.entries
            ?.sortedByDescending { it.value }
            ?.joinToString("  ") { "${it.key} ${String.format(java.util.Locale.US, "%.1f", it.value)}%" }
            ?: "Belum tersedia • ${report.status}"
        val lastDetection = preferences.getString(profileKey(KEY_LAST_DETECTION), "Belum ada") ?: "Belum ada"
        profileButton.text = "GAME: ${getActiveGameName().uppercase(java.util.Locale.ROOT)}  ▾"
        val rateText = String.format(java.util.Locale.US, "%.1f", rate)
        val validationMetrics = if (report.baselineBrierScore != null && report.transitionBrierScore != null) {
            val baseline = String.format(java.util.Locale.US, "%.3f", report.baselineBrierScore)
            val transition = String.format(java.util.Locale.US, "%.3f", report.transitionBrierScore)
            val improvement = String.format(java.util.Locale.US, "%.1f", report.relativeBrierImprovement ?: 0.0)
            "UJI HOLDOUT: ${report.scoredHoldoutCount}/${report.holdoutCount} data dinilai • Brier $baseline → $transition • perubahan $improvement%"
        } else {
            "UJI HOLDOUT: belum cukup data"
        }
        summaryView.text = "GAME PROFILE: ${getActiveGameName()}\nWIN $wins    LOSS $losses    TOTAL $total\nRASIO WIN $rateText%\nAUTO DETECT: $lastDetection\n\nPREDICTION ENGINE\nData: ${report.sampleCount} • Entropi: ${String.format(java.util.Locale.US, "%.2f", report.entropyBits)} bit\n$forecastText\n$validationMetrics\nValidasi: ${report.explanation}\n\n$ocrStatus\nTeks: $visibleText"
    }


    private fun profileKey(base: String): String =
        if (activeGameId == DEFAULT_GAME_ID) base else "${base}_${activeGameId}"

    private fun readProfiles(): JSONArray {
        val raw = preferences.getString(KEY_GAME_PROFILES, null)
        if (raw.isNullOrBlank()) {
            return JSONArray().put(JSONObject().put("id", DEFAULT_GAME_ID).put("name", "DEFAULT"))
        }
        return try { JSONArray(raw) } catch (_: Exception) {
            JSONArray().put(JSONObject().put("id", DEFAULT_GAME_ID).put("name", "DEFAULT"))
        }
    }

    private fun getActiveGameName(): String {
        val profiles = readProfiles()
        for (i in 0 until profiles.length()) {
            val item = profiles.optJSONObject(i) ?: continue
            if (item.optString("id") == activeGameId) return item.optString("name", "DEFAULT")
        }
        return "DEFAULT"
    }

    private fun showGameProfiles() {
        val profiles = readProfiles()
        val labels = ArrayList<String>()
        val ids = ArrayList<String>()
        for (i in 0 until profiles.length()) {
            val item = profiles.optJSONObject(i) ?: continue
            ids.add(item.optString("id"))
            labels.add(item.optString("name", "GAME"))
        }
        labels.add("+ TAMBAH PROFIL GAME")
        val dialog = AlertDialog.Builder(this)
            .setTitle("PILIH PROFIL GAME")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == ids.size) promptNewGameProfile()
                else if (which in ids.indices) switchGameProfile(ids[which])
            }
            .setNegativeButton("TUTUP", null)
            .create()
        dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dialog.show()
    }

    private fun promptNewGameProfile() {
        val input = EditText(this).apply {
            hint = "Nama game (contoh: Mahjong Ways)"
            setSingleLine(true)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("PROFIL GAME BARU")
            .setView(input)
            .setNegativeButton("BATAL", null)
            .setPositiveButton("SIMPAN") { _, _ ->
                val name = input.text.toString().trim().take(32)
                if (name.isBlank()) return@setPositiveButton
                val id = name.lowercase(java.util.Locale.ROOT)
                    .replace(Regex("[^a-z0-9]+"), "-").trim('-')
                    .take(24).ifBlank { "game" } + "-" + System.currentTimeMillis().toString().takeLast(6)
                val profiles = readProfiles()
                profiles.put(JSONObject().put("id", id).put("name", name))
                preferences.edit().putString(KEY_GAME_PROFILES, profiles.toString()).apply()
                switchGameProfile(id)
            }
            .create()
        dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        dialog.show()
    }

    private fun switchGameProfile(gameId: String) {
        activeGameId = gameId
        preferences.edit().putString(KEY_ACTIVE_GAME, gameId).apply()
        candidateOutcome = null
        candidateFrames = 0
        neutralFrames = 0
        eventLatched = false
        refreshSummary()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        overlayView?.let { try { windowManager?.removeView(it) } catch (_: Exception) {} }
        overlayView = null
        minimizeButton = null
        headerTitle = null
        if (receiverRegistered) {
            try { unregisterReceiver(ocrReceiver) } catch (_: Exception) {}
            receiverRegistered = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
        else {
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
        private const val KEY_X = "overlay_x"
        private const val KEY_Y = "overlay_y"
        private const val KEY_WIDTH = "overlay_width"
        private const val KEY_OPACITY = "overlay_opacity"
        private const val KEY_HISTORY = "result_history"
        private const val KEY_LAST_DETECTION = "last_detection"
        private const val KEY_GAME_PROFILES = "game_profiles"
        private const val KEY_ACTIVE_GAME = "active_game_profile"
        private const val KEY_LAST_OCR_TIME = "last_processed_ocr_time"
        private const val DEFAULT_GAME_ID = "game-default"
        private const val MAX_HISTORY = 5000
        private const val CHANNEL_ID = "ai_slot_floating"
        private const val NOTIFICATION_ID = 4101
    }
}
