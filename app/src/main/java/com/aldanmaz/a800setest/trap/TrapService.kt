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
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.UseCase
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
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
 * Hareket algılandığında fotoğraf çeker veya 10 sn video kaydeder, galeriye kaydeder,
 * bildirim gönderir ve istenirse Google Drive'a yükler.
 *
 * Not: Android 14+ kamera ön plan servisinin arka plandan başlatılmasına izin vermez;
 * bu yüzden servis her zaman [TrapActivity] görünürken başlatılır.
 */
class TrapService : LifecycleService() {

    private lateinit var settings: TrapSettings
    private lateinit var uploader: DriveUploader
    private lateinit var analysisExecutor: ExecutorService
    private val handler = Handler(Looper.getMainLooper())

    private var cameraProvider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null
    private var detector: MotionDetector? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var lastAnalyzedAt = 0L
    private var lastCaptureAt = 0L
    private var startedAt = 0L

    @Volatile
    private var capturing = false

    override fun onCreate() {
        super.onCreate()
        settings = TrapSettings(this)
        uploader = DriveUploader(this, settings)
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
                val notes = bindUseCases(provider)
                startedAt = SystemClock.elapsedRealtime()
                val modeText = if (settings.nightMode) "Gece modu" else "Nöbette"
                TrapState.update {
                    it.copy(
                        running = true,
                        lastEvent = "$modeText, hareket bekleniyor…" +
                            if (notes.isNotEmpty()) "\n" + notes else ""
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Kamera başlatılamadı", e)
                TrapState.update { it.copy(running = false, lastEvent = "Kamera başlatılamadı: ${e.message}") }
                stopTrap()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /** @return kullanıcıya gösterilecek uyarılar (ör. flaş yok) */
    private fun bindUseCases(provider: ProcessCameraProvider): String {
        provider.unbindAll()
        val night = settings.nightMode
        val flash = settings.flash

        detector = MotionDetector(
            pixelThreshold = if (night) MotionDetector.NIGHT_PIXEL_THRESHOLD else MotionDetector.DAY_PIXEL_THRESHOLD,
            areaRatio = MotionDetector.areaRatioFor(settings.sensitivity),
            blockSize = if (night) MotionDetector.NIGHT_BLOCK else MotionDetector.DAY_BLOCK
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

        val useCases = mutableListOf<UseCase>(analysis)
        imageCapture = null
        videoCapture = null
        when (settings.captureMode) {
            CaptureOption.PHOTO -> {
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setFlashMode(
                        when (flash) {
                            FlashOption.AUTO -> ImageCapture.FLASH_MODE_AUTO
                            FlashOption.ON -> ImageCapture.FLASH_MODE_ON
                            else -> ImageCapture.FLASH_MODE_OFF
                        }
                    )
                    .build()
                imageCapture = capture
                useCases += capture
            }
            CaptureOption.VIDEO -> {
                // 720p: Drive'a yüklemek ve depolama için makul boyut.
                val recorder = Recorder.Builder()
                    .setQualitySelector(
                        QualitySelector.from(
                            Quality.HD,
                            FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
                        )
                    )
                    .build()
                val video = VideoCapture.withOutput(recorder)
                videoCapture = video
                useCases += video
            }
        }

        val selector = if (settings.useFrontCamera) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }
        val boundCamera = provider.bindToLifecycle(this, selector, *useCases.toTypedArray())
        camera = boundCamera

        val notes = mutableListOf<String>()
        val hasFlash = boundCamera.cameraInfo.hasFlashUnit()
        if (flash != FlashOption.OFF && !hasFlash) notes += "Bu kamerada flaş yok."
        if (flash == FlashOption.TORCH && hasFlash) boundCamera.cameraControl.enableTorch(true)

        if (night) {
            // Pozlamayı en yükseğe al: karanlıkta daha parlak görüntü.
            val exposure = boundCamera.cameraInfo.exposureState
            if (exposure.isExposureCompensationSupported) {
                boundCamera.cameraControl.setExposureCompensationIndex(exposure.exposureCompensationRange.upper)
            }
        }
        return notes.joinToString(" ")
    }

    /** Pil için yaklaşık 4 kare/sn işler. */
    private fun analyze(image: ImageProxy) {
        image.use {
            val now = SystemClock.elapsedRealtime()
            if (now - lastAnalyzedAt < ANALYSIS_INTERVAL_MS) return
            lastAnalyzedAt = now

            // Referans kare her durumda güncellensin diye önce işlenir.
            val motion = detector?.process(it) ?: return
            // Otomatik pozlama otursun diye ilk saniyeleri yok say.
            if (now - startedAt < WARMUP_MS) return
            if (!motion || capturing) return
            if (now - lastCaptureAt < settings.cooldownSeconds * 1000L) return

            lastCaptureAt = now
            capturing = true
            handler.post {
                when (settings.captureMode) {
                    CaptureOption.PHOTO -> capturePhoto()
                    CaptureOption.VIDEO -> recordVideo()
                }
            }
        }
    }

    private fun timestampName() =
        "FOTOKAPAN_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    private fun capturePhoto() {
        val capture = imageCapture ?: run { capturing = false; return }

        val name = timestampName()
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
                    finishCapture("Fotoğraf", "$name.jpg", "image/jpeg", output.savedUri)
                }

                override fun onError(exception: ImageCaptureException) {
                    Log.e(TAG, "Fotoğraf kaydedilemedi", exception)
                    capturing = false
                    lastCaptureAt = SystemClock.elapsedRealtime()
                    TrapState.update { it.copy(lastEvent = "Kayıt hatası: ${exception.message}") }
                }
            }
        )
    }

    private fun recordVideo() {
        val video = videoCapture ?: run { capturing = false; return }

        val name = timestampName()
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Fotokapan")
        }
        val options = MediaStoreOutputOptions.Builder(
            contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(values).build()

        setVideoTorch(true)
        TrapState.update { it.copy(lastEvent = "Video kaydediliyor (${VIDEO_SECONDS} sn)…") }

        val recording = video.output
            .prepareRecording(this, options)
            .start(ContextCompat.getMainExecutor(this)) { event ->
                if (event is VideoRecordEvent.Finalize) {
                    setVideoTorch(false)
                    activeRecording = null
                    if (event.hasError()) {
                        Log.e(TAG, "Video hatası: ${event.error}", event.cause)
                        capturing = false
                        lastCaptureAt = SystemClock.elapsedRealtime()
                        TrapState.update { it.copy(lastEvent = "Video hatası (kod ${event.error})") }
                    } else {
                        finishCapture("Video", "$name.mp4", "video/mp4", event.outputResults.outputUri)
                    }
                }
            }
        activeRecording = recording
        handler.postDelayed({ recording.stop() }, VIDEO_SECONDS * 1000L)
    }

    /** Video sırasında flaş: Açık -> hep, Oto -> yalnızca karanlıkta. Sürekli mod zaten açık. */
    private fun setVideoTorch(on: Boolean) {
        val cam = camera ?: return
        if (!cam.cameraInfo.hasFlashUnit()) return
        when (settings.flash) {
            FlashOption.ON -> cam.cameraControl.enableTorch(on)
            FlashOption.AUTO -> {
                val dark = (detector?.meanLuma ?: 255.0) < MotionDetector.DARK_LUMA
                cam.cameraControl.enableTorch(on && dark)
            }
            else -> Unit
        }
    }

    private fun finishCapture(kind: String, fileName: String, mime: String, uri: Uri?) {
        capturing = false
        lastCaptureAt = SystemClock.elapsedRealtime() // bekleme süresi kayıt bitince başlar
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        var total = 0
        TrapState.update {
            total = it.captureCount + 1
            it.copy(captureCount = total, lastEvent = "Hareket algılandı: $time ($kind)")
        }
        notifyMotion(time, total, kind)

        if (settings.driveUpload && settings.driveConnected && uri != null) {
            TrapState.update { it.copy(driveStatus = "Drive'a yükleniyor: $fileName") }
            uploader.upload(uri, fileName, mime) { _, message ->
                TrapState.update { it.copy(driveStatus = message) }
            }
        }
    }

    private fun notifyMotion(time: String, total: Int, kind: String) {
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
            .setContentText("$time • $kind • toplam $total kayıt")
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
        handler.removeCallbacksAndMessages(null)
        runCatching { activeRecording?.stop() }
        runCatching { camera?.cameraControl?.enableTorch(false) }
        runCatching { cameraProvider?.unbindAll() }
        TrapState.update { it.copy(running = false, lastEvent = "Durduruldu.") }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        runCatching { cameraProvider?.unbindAll() }
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        analysisExecutor.shutdown()
        uploader.shutdown() // sıradaki yüklemeler bitene kadar çalışır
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
        private const val VIDEO_SECONDS = 10

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, TrapService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, TrapService::class.java).setAction(ACTION_STOP))
        }
    }
}
