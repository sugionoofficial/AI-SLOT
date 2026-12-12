package com.sugionoofficial.aislot

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.content.pm.ServiceInfo
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.atomic.AtomicBoolean

class ScreenCaptureService : Service() {
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val processing = AtomicBoolean(false)
    private var lastProcessedAt = 0L
    private val preferences by lazy { getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startCaptureForeground()
        workerThread = HandlerThread("AI-SLOT-OCR").also { it.start() }
        workerHandler = Handler(workerThread!!.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopCapture()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val resultData = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != android.app.Activity.RESULT_OK || resultData == null) {
            saveStatus("Izin screen capture tidak tersedia.")
            stopSelf()
            return START_NOT_STICKY
        }

        if (mediaProjection == null) startProjection(resultCode, resultData)
        return START_NOT_STICKY
    }

    private fun startCaptureForeground() {
        val stopIntent = Intent(this, ScreenCaptureService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this, 4104, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("AI-SLOT: OCR aktif")
                .setContentText("Layar sedang dianalisis secara lokal. Tekan Hentikan untuk mengakhiri.")
                .setSmallIcon(android.R.drawable.ic_menu_search)
                .setOngoing(true)
                .addAction(Notification.Action.Builder(null, "Hentikan", stopPendingIntent).build())
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("AI-SLOT: OCR aktif")
                .setContentText("Layar sedang dianalisis secara lokal.")
                .setSmallIcon(android.R.drawable.ic_menu_search)
                .setOngoing(true)
                .addAction(android.R.drawable.ic_media_pause, "Hentikan", stopPendingIntent)
                .build()
        }
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "AI-SLOT Screen OCR", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun startProjection(resultCode: Int, resultData: Intent) {
        try {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            mediaProjection = manager.getMediaProjection(resultCode, resultData)
            val projection = mediaProjection ?: throw IllegalStateException("MediaProjection tidak tersedia.")

            projection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    stopCapture()
                }
            }, Handler(mainLooper))

            val metrics = resources.displayMetrics
            val width = metrics.widthPixels.coerceAtLeast(1)
            val height = metrics.heightPixels.coerceAtLeast(1)
            val density = metrics.densityDpi

            imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
            imageReader?.setOnImageAvailableListener({ reader ->
                val image = try { reader.acquireLatestImage() } catch (_: Exception) { null }
                if (image != null) processFrame(image)
            }, workerHandler)

            virtualDisplay = projection.createVirtualDisplay(
                "AI-SLOT-ScreenCapture",
                width,
                height,
                density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader?.surface,
                null,
                workerHandler
            )

            saveStatus("OCR aktif. Menunggu teks yang terlihat di layar...")
        } catch (error: Exception) {
            saveStatus("Gagal memulai OCR: ${error.message ?: "kesalahan tidak diketahui"}")
            stopCapture()
        }
    }

    private fun processFrame(image: Image) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastProcessedAt < 1500L || !processing.compareAndSet(false, true)) {
            image.close()
            return
        }
        lastProcessedAt = now

        val bitmap = try {
            imageToBitmap(image)
        } catch (_: Exception) {
            null
        } finally {
            image.close()
        }

        if (bitmap == null) {
            processing.set(false)
            return
        }

        val input = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(input)
            .addOnSuccessListener { result ->
                val recognized = result.text
                    .replace(Regex("[\\t ]+"), " ")
                    .trim()
                    .take(MAX_OCR_CHARS)
                if (recognized.isNotBlank()) {
                    preferences.edit()
                        .putString(KEY_OCR_TEXT, recognized)
                        .putLong(KEY_OCR_TIME, System.currentTimeMillis())
                        .apply()
                    sendBroadcast(Intent(ACTION_OCR_UPDATED).setPackage(packageName))
                }
            }
            .addOnFailureListener { error ->
                saveStatus("OCR gagal membaca frame: ${error.message ?: "coba lagi"}")
            }
            .addOnCompleteListener {
                bitmap.recycle()
                processing.set(false)
            }
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        padded.recycle()
        return cropped
    }

    private fun saveStatus(status: String) {
        preferences.edit().putString(KEY_OCR_STATUS, status).apply()
        sendBroadcast(Intent(ACTION_OCR_UPDATED).setPackage(packageName))
    }

    private fun stopCapture() {
        try { virtualDisplay?.release() } catch (_: Exception) { }
        virtualDisplay = null
        try { imageReader?.setOnImageAvailableListener(null, null); imageReader?.close() } catch (_: Exception) { }
        imageReader = null
        try { mediaProjection?.stop() } catch (_: Exception) { }
        mediaProjection = null
        saveStatus("OCR dihentikan.")
        stopSelf()
    }

    override fun onDestroy() {
        try { virtualDisplay?.release() } catch (_: Exception) { }
        try { imageReader?.close() } catch (_: Exception) { }
        try { mediaProjection?.stop() } catch (_: Exception) { }
        try { recognizer.close() } catch (_: Exception) { }
        workerThread?.quitSafely()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE) else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_STOP = "com.sugionoofficial.aislot.STOP_SCREEN_CAPTURE"
        const val ACTION_OCR_UPDATED = "com.sugionoofficial.aislot.OCR_UPDATED"
        const val EXTRA_RESULT_CODE = "capture_result_code"
        const val EXTRA_RESULT_DATA = "capture_result_data"
        const val PREFS_NAME = "ai_slot_session"
        const val KEY_OCR_TEXT = "last_ocr_text"
        const val KEY_OCR_TIME = "last_ocr_time"
        const val KEY_OCR_STATUS = "ocr_status"
        private const val CHANNEL_ID = "ai_slot_screen_ocr"
        private const val NOTIFICATION_ID = 4103
        private const val MAX_OCR_CHARS = 900
    }
}
