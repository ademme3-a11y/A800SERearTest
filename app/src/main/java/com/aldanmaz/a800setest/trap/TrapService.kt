package com.aldanmaz.a800setest.trap

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.os.BatteryManager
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
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Kamerayı arka planda açık tutan ön plan servisi.
 * Hareket algılandığında fotoğraf çeker veya 10 sn video kaydeder, galeriye kaydeder,
 * bildirim gönderir ve istenirse Google Drive / Telegram'a iletir.
 * Telegram'dan gelen komutlarla anlık görüntü ve "canlı" görüntü sağlar.
 *
 * Not: Android 14+ kamera ön plan servisinin arka plandan başlatılmasına izin vermez;
 * bu yüzden servis her zaman [TrapActivity] görünürken başlatılır.
 */
class TrapService : LifecycleService() {

    private lateinit var settings: TrapSettings
    private lateinit var uploader: DriveUploader
    private lateinit var analysisExecutor: ExecutorService
    private lateinit var telegramExecutor: ExecutorService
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
    private var remoteRequested = false

    // Telegram
    private var bot: TelegramBot? = null
    private var chatId = 0L
    private val pollGeneration = AtomicInteger(0)

    @Volatile
    private var snapshotCallback: ((ByteArray) -> Unit)? = null
    private var liveActive = false
    private var liveEndAt = 0L
    private var liveIntervalMs = 3000L

    @Volatile
    private var liveMessageId = 0L

    override fun onCreate() {
        super.onCreate()
        settings = TrapSettings(this)
        uploader = DriveUploader(this, settings)
        analysisExecutor = Executors.newSingleThreadExecutor()
        telegramExecutor = Executors.newSingleThreadExecutor()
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
                setupTelegram()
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

        // 1280x960: hareket algılama için yeterince hafif, Telegram anlık görüntüsü için okunaklı.
        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(
                        ResolutionStrategy(
                            Size(1280, 960),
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
                // ~5 MP ile sınırlı: 50 MP'lik dosya Telegram'ın boyut sınırına takılır ve yüklemesi yavaştır.
                val capture = ImageCapture.Builder()
                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                ResolutionStrategy(
                                    Size(2560, 1920),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER
                                )
                            )
                            .build()
                    )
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
                // 720p: Drive/Telegram'a yüklemek ve depolama için makul boyut.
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

    /** Pil için hareket analizi yaklaşık 4 kare/sn çalışır; anlık görüntü istekleri sınırlamaya takılmaz. */
    private fun analyze(image: ImageProxy) {
        image.use {
            snapshotCallback?.let { callback ->
                snapshotCallback = null
                runCatching { callback(frameToJpeg(image)) }
                    .onFailure { e -> Log.e(TAG, "Anlık görüntü alınamadı", e) }
            }

            val now = SystemClock.elapsedRealtime()
            if (now - lastAnalyzedAt < ANALYSIS_INTERVAL_MS) return
            lastAnalyzedAt = now

            // Referans kare her durumda güncellensin diye önce işlenir.
            val motion = detector?.process(image) ?: return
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

    private fun frameToJpeg(image: ImageProxy): ByteArray {
        val bitmap = image.toBitmap()
        val rotation = image.imageInfo.rotationDegrees
        val upright = if (rotation != 0) {
            Bitmap.createBitmap(
                bitmap, 0, 0, bitmap.width, bitmap.height,
                Matrix().apply { postRotate(rotation.toFloat()) },
                true
            )
        } else {
            bitmap
        }
        val out = ByteArrayOutputStream()
        upright.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return out.toByteArray()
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
                        remoteRequested = false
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
        val remote = remoteRequested
        remoteRequested = false
        val title = if (remote) "Uzaktan istek" else "Hareket algılandı"
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        var total = 0
        TrapState.update {
            total = it.captureCount + 1
            it.copy(captureCount = total, lastEvent = "$title: $time ($kind)")
        }
        notifyMotion(title, time, total, kind)

        if (uri == null) return

        if (settings.driveUpload && settings.driveConnected) {
            TrapState.update { it.copy(driveStatus = "Drive'a yükleniyor: $fileName") }
            uploader.upload(uri, fileName, mime) { _, message ->
                TrapState.update { it.copy(driveStatus = message) }
            }
        }
        if (bot != null && (settings.telegramSend || remote)) {
            sendFileToTelegram(uri, kind, "$title • $time")
        }
    }

    // ---------------------------------------------------------------------------------------
    // Telegram
    // ---------------------------------------------------------------------------------------

    private fun setupTelegram() {
        val token = settings.telegramToken
        val chat = settings.telegramChatId
        if (token.isBlank() || chat == 0L || !(settings.telegramSend || settings.telegramCommands)) {
            bot = null
            return
        }
        bot = TelegramBot(token)
        chatId = chat
        if (settings.telegramCommands) startPolling()
        tgText(
            "Fotokapan nöbette ✓" +
                if (settings.telegramCommands) "\nKomutlar için /yardim" else ""
        )
    }

    private fun tgError(e: Throwable) {
        val message = bot?.safeMessage(e) ?: e.message ?: "bilinmeyen hata"
        Log.w(TAG, "Telegram: $message")
        TrapState.update { it.copy(telegramStatus = "Telegram hatası: $message") }
    }

    private fun tgText(text: String) {
        val b = bot ?: return
        telegramExecutor.execute {
            runCatching { b.sendMessage(chatId, text) }.onFailure { tgError(it) }
        }
    }

    private fun sendFileToTelegram(uri: Uri, kind: String, caption: String) {
        val b = bot ?: return
        telegramExecutor.execute {
            try {
                TrapState.update { it.copy(telegramStatus = "Telegram'a gönderiliyor…") }
                val size = contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize }
                    ?: throw IOException("dosya açılamadı")
                val writer: (java.io.OutputStream) -> Unit = { out ->
                    contentResolver.openInputStream(uri)?.use { it.copyTo(out) }
                        ?: throw IOException("dosya okunamadı")
                }
                if (kind == "Video") {
                    b.sendVideo(chatId, caption, size, writer)
                } else {
                    b.sendPhoto(chatId, caption, size, writer)
                }
                TrapState.update { it.copy(telegramStatus = "Telegram'a gönderildi ($kind).") }
            } catch (e: Exception) {
                tgError(e)
            }
        }
    }

    /**
     * Telegram'dan komut dinleme (long polling). Yalnızca ayarlanan sohbetten gelen komutlar işlenir.
     * Başlamadan önceki eski komutlar atlanır.
     */
    private fun startPolling() {
        val b = bot ?: return
        val generation = pollGeneration.incrementAndGet()
        Thread {
            var offset = 0L
            runCatching { b.getUpdates(-1, 0).lastOrNull()?.let { offset = it.id + 1 } }
            while (pollGeneration.get() == generation) {
                try {
                    for (update in b.getUpdates(offset, 25)) {
                        offset = update.id + 1
                        if (update.chatId == chatId && update.text.startsWith("/")) {
                            handler.post { handleCommand(update.text) }
                        }
                    }
                } catch (e: Exception) {
                    if (pollGeneration.get() != generation) break
                    tgError(e)
                    runCatching { Thread.sleep(5000) }
                }
            }
        }.apply {
            isDaemon = true
            name = "fotokapan-telegram"
            start()
        }
    }

    private fun handleCommand(text: String) {
        val parts = text.trim().split(Regex("\\s+"))
        val command = parts[0].substringBefore('@').lowercase(Locale.ROOT)
        when (command) {
            "/foto" -> requestSnapshot { jpeg -> sendSnapshot(jpeg, "Anlık görüntü") }
            "/canli" -> startLive(parts)
            "/dur" -> if (liveActive) stopLive(true) else tgText("Canlı görüntü zaten kapalı.")
            "/video" -> remoteVideo()
            "/flas" -> remoteFlash(parts.getOrNull(1))
            "/durum" -> tgText(statusText())
            "/yardim", "/start", "/help" -> tgText(HELP_TEXT)
            else -> tgText("Bilinmeyen komut. /yardim")
        }
    }

    /** Bir sonraki kareyi JPEG'e çevirip [sink]'e verir. */
    private fun requestSnapshot(sink: (ByteArray) -> Unit) {
        if (camera == null) {
            tgText("Kamera hazır değil.")
            return
        }
        snapshotCallback = sink
    }

    private fun timeLabel() = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())

    private fun sendSnapshot(jpeg: ByteArray, label: String) {
        val b = bot ?: return
        telegramExecutor.execute {
            try {
                b.sendPhoto(chatId, "$label • ${timeLabel()}", jpeg.size.toLong()) { it.write(jpeg) }
            } catch (e: Exception) {
                tgError(e)
            }
        }
    }

    private fun startLive(parts: List<String>) {
        val seconds = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(2, 60) ?: 3
        val minutes = parts.getOrNull(2)?.toIntOrNull()?.coerceIn(1, 60) ?: 10
        liveIntervalMs = seconds * 1000L
        liveEndAt = SystemClock.elapsedRealtime() + minutes * 60_000L
        liveMessageId = 0L
        liveActive = true
        handler.removeCallbacks(liveTick)
        handler.post(liveTick)
        tgText("Canlı görüntü başladı: $seconds sn aralıkla, $minutes dk. Durdurmak için /dur")
    }

    private fun stopLive(notify: Boolean) {
        liveActive = false
        handler.removeCallbacks(liveTick)
        if (notify) tgText("Canlı görüntü durdu.")
    }

    private val liveTick = object : Runnable {
        override fun run() {
            if (!liveActive) return
            if (SystemClock.elapsedRealtime() >= liveEndAt) {
                stopLive(true)
                return
            }
            if (snapshotCallback == null) requestSnapshot { jpeg -> sendLiveFrame(jpeg) }
            handler.postDelayed(this, liveIntervalMs)
        }
    }

    /** İlk kare yeni mesaj olarak gider, sonrakiler aynı mesajın görüntüsünü günceller. */
    private fun sendLiveFrame(jpeg: ByteArray) {
        val b = bot ?: return
        telegramExecutor.execute {
            val caption = "Canlı • ${timeLabel()}"
            try {
                if (liveMessageId != 0L) {
                    try {
                        b.editPhoto(chatId, liveMessageId, caption, jpeg.size.toLong()) { it.write(jpeg) }
                        return@execute
                    } catch (e: IOException) {
                        liveMessageId = 0L // mesaj düzenlenemedi: yenisini gönder
                    }
                }
                liveMessageId = b.sendPhoto(chatId, caption, jpeg.size.toLong()) { it.write(jpeg) }
            } catch (e: Exception) {
                tgError(e)
            }
        }
    }

    private fun remoteVideo() {
        if (settings.captureMode != CaptureOption.VIDEO) {
            tgText("Video için Fotokapan ekranında \"10 sn video\" modunu seçip yeniden başlat. Şimdilik /foto kullanabilirsin.")
            return
        }
        if (capturing) {
            tgText("Şu an bir kayıt sürüyor.")
            return
        }
        capturing = true
        remoteRequested = true
        tgText("10 sn video kaydediliyor, bitince gönderilecek…")
        recordVideo()
    }

    private fun remoteFlash(argument: String?) {
        val cam = camera
        if (cam == null || !cam.cameraInfo.hasFlashUnit()) {
            tgText("Bu kamerada flaş yok.")
            return
        }
        when (argument?.lowercase(Locale.ROOT)) {
            "ac", "aç", "on" -> {
                cam.cameraControl.enableTorch(true)
                tgText("Flaş açıldı.")
            }
            "kapat", "off" -> {
                cam.cameraControl.enableTorch(false)
                tgText("Flaş kapatıldı.")
            }
            else -> tgText("Kullanım: /flas ac veya /flas kapat")
        }
    }

    private fun statusText(): String {
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let {
            val level = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = it.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level >= 0 && scale > 0) "%${level * 100 / scale}" else "?"
        } ?: "?"
        val snapshot = TrapState.state.value
        return buildString {
            append("Durum: nöbette\n")
            append("Mod: ${settings.captureMode.label}")
            if (settings.nightMode) append(" + gece")
            append("\nFlaş: ${settings.flash.label}\n")
            append("Kayıt sayısı: ${snapshot.captureCount}\n")
            append("Ortam ışığı: ${detector?.meanLuma?.toInt() ?: "?"}/255\n")
            append("Pil: $battery\n")
            append("Canlı görüntü: ${if (liveActive) "açık" else "kapalı"}\n")
            append("Son olay: ${snapshot.lastEvent}")
        }
    }

    // ---------------------------------------------------------------------------------------

    private fun notifyMotion(title: String, time: String, total: Int, kind: String) {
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
            .setContentTitle(title)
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
        liveActive = false
        pollGeneration.incrementAndGet()
        handler.removeCallbacksAndMessages(null)
        runCatching { activeRecording?.stop() }
        runCatching { camera?.cameraControl?.enableTorch(false) }
        runCatching { cameraProvider?.unbindAll() }
        TrapState.update { it.copy(running = false, lastEvent = "Durduruldu.") }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        liveActive = false
        pollGeneration.incrementAndGet()
        handler.removeCallbacksAndMessages(null)
        runCatching { cameraProvider?.unbindAll() }
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        analysisExecutor.shutdown()
        telegramExecutor.shutdown() // sıradaki gönderimler bitene kadar çalışır
        uploader.shutdown()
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

        private const val HELP_TEXT =
            "Komutlar:\n" +
                "/foto – anlık görüntü\n" +
                "/canli [sn] [dk] – kendini güncelleyen canlı görüntü (varsayılan 3 sn, 10 dk)\n" +
                "/dur – canlı görüntüyü durdur\n" +
                "/video – 10 sn video (video modunda)\n" +
                "/flas ac | kapat – flaşı aç/kapat\n" +
                "/durum – pil, ışık, kayıt sayısı"

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, TrapService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, TrapService::class.java).setAction(ACTION_STOP))
        }
    }
}
