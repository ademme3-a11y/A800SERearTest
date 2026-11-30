package com.aldanmaz.a800setest.trap

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Kamerayı arka planda açık tutan ön plan servisi.
 * Hareket algılandığında fotoğraf çeker, galeriye (Pictures/Fotokapan) kaydeder ve bildirim gönderir.
 *
 * Not: Android 14+ kamera ön plan servisinin arka plandan başlatılmasına izin vermez;
 * bu yüzden servis her zaman [TrapActivity] görünürken başlatılır.
 */
class TrapService : LifecycleService() {

    private lateinit var settings: TrapSettings
    private lateinit var analysisExecutor: ExecutorService
    private var cameraProvider: ProcessCameraProvider? = null
    private var imageCapture: ImageCapture? = null
    private var detector: MotionDetector? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var lastAnalyzedAt = 0L
    private var lastCaptureAt = 0L
    private var startedAt = 0L
    private var capturing = false

    override fun onCreate() {
        super.onCreate()
        settings = TrapSettings(this)
        analysisExecutor = Executors.newSingleThreadExecutor()
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) {
            stopTrap()
            return START_NOT_STICKY
        }
        if (!hasCameraPermission()) {
            TrapState.update { it.copy(running = false, lastEvent = "Kamera izni yok.") }
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        startCamera()
        // STICKY değil: Android 14+ kamera servisinin arka plandan yeniden başlatılmasına izin vermez.
        return START_NOT_STICKY
    }

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    private fun startInForeground() {
        val notification = buildServiceNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                SERVICE_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            )
        } else {
            startForeground(SERVICE_NOTIFICATION_ID, notification)
        }
        if (wakeLock == null) {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fotokapan:analysis").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                cameraProvider = provider
                bindUseCases(provider)
                startedAt = SystemClock.elapsedRealtime()
                TrapState.update { it.copy(running = true, lastEvent = "Nöbette, hareket bekleniyor…") }
            } catch (e: Exception) {
                Log.e(TAG, "Kamera başlatılamadı", e)
                TrapState.update { it.copy(running = false, lastEvent = "Kamera başlatılamadı: ${e.message}") }
                stopTrap()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun bindUseCases(provider: ProcessCameraProvider) {
        provider.unbindAll()

        detector = MotionDetector(
            pixelThreshold = MotionDetector.DEFAULT_PIXEL_THRESHOLD,
            areaRatio = MotionDetector.areaRatioFor(settings.sensitivity)
        )

        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(640, 480),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                        )
                    )
                    .build()
            )
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
            .also { it.setAnalyzer(analysisExecutor) { image -> analyze(image) } }

        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()
        imageCapture = capture

        val selector = if (settings.useFrontCamera) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }

        provider.bindToLifecycle(this, selector, analysis, capture)
    }

    /** Pil için yaklaşık 4 kare/sn işler. */
    private fun analyze(image: androidx.camera.core.ImageProxy) {
        image.use {
            val now = SystemClock.elapsedRealtime()
            if (now - lastAnalyzedAt < ANALYSIS_INTERVAL_MS) return
            lastAnalyzedAt = now

            val motion = detector?.process(it) ?: return
            // Otomatik pozlama otursun diye ilk saniyeleri yok say.
            if (now - startedAt < WARMUP_MS) return
            if (!motion || capturing) return
            if (now - lastCaptureAt < settings.cooldownSeconds * 1000L) return

            lastCaptureAt = now
            capturePhoto()
        }
    }

    private fun capturePhoto() {
        val capture = imageCapture ?: return
        capturing = true

        val name = "FOTOKAPAN_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Fotokapan")
        }
        val options = ImageCapture.OutputFileOptions.Builder(
            contentResolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            values
        ).build()

        capture.takePicture(
            options,
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    capturing = false
                    detector?.reset() // çekim sonrası yeni referans kare al
                    val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                    var total = 0
                    TrapState.update {
                        total = it.photoCount + 1
                        it.copy(photoCount = total, lastEvent = "Hareket algılandı: $time")
                    }
                    notifyMotion(time, total)
                }

                override fun onError(exception: ImageCaptureException) {
                    capturing = false
                    Log.e(TAG, "Fotoğraf kaydedilemedi", exception)
                    TrapState.update { it.copy(lastEvent = "Kayıt hatası: ${exception.message}") }
                }
            }
        )
    }

    private fun notifyMotion(time: String, total: Int) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return

        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, TrapActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_MOTION)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Hareket algılandı")
            .setContentText("$time • toplam $total fotoğraf")
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        NotificationManagerCompat.from(this).notify(MOTION_NOTIFICATION_ID, notification)
    }

    private fun buildServiceNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, TrapActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, TrapService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_SERVICE)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("Fotokapan çalışıyor")
            .setContentText("Hareket bekleniyor")
            .setContentIntent(openApp)
            .setOngoing(true)
            .addAction(0, "Durdur", stop)
            .build()
    }

    private fun createChannels() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_SERVICE, "Fotokapan servisi", NotificationManager.IMPORTANCE_LOW)
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_MOTION, "Hareket bildirimleri", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    private fun stopTrap() {
        runCatching { cameraProvider?.unbindAll() }
        TrapState.update { it.copy(running = false, lastEvent = "Durduruldu.") }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        runCatching { cameraProvider?.unbindAll() }
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        analysisExecutor.shutdown()
        TrapState.update { it.copy(running = false) }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "TrapService"
        const val ACTION_STOP = "com.aldanmaz.a800setest.trap.STOP"
        private const val CHANNEL_SERVICE = "fotokapan_service"
        private const val CHANNEL_MOTION = "fotokapan_motion"
        private const val SERVICE_NOTIFICATION_ID = 1001
        private const val MOTION_NOTIFICATION_ID = 1002
        private const val ANALYSIS_INTERVAL_MS = 250L
        private const val WARMUP_MS = 3000L

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, TrapService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, TrapService::class.java).setAction(ACTION_STOP))
        }
    }
}
