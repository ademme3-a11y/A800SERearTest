package com.aldanmaz.a800setest

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.compose.ui.viewinterop.AndroidView

private const val STREAM_URL = "rtsp://192.168.1.1/liveRTSP/livestream/12"
private const val PREFS_NAME = "a800se_wifi_settings"
private const val PREF_SSID = "camera_ssid"
private const val PREF_PASSWORD = "camera_password"

@OptIn(UnstableApi::class)
class MainActivity : ComponentActivity() {
    private val statusText = mutableStateOf("Hazır — 70mai Wi-Fi bilgilerini girin.")
    private val playerState = mutableStateOf<ExoPlayer?>(null)
    private val mirrorState = mutableStateOf(false)

    private lateinit var connectivityManager: ConnectivityManager
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var networkBound = false
    private var activeNetwork: Network? = null
    private var resettingPlayer = false
    private var retryScheduled = false
    private var bufferingStartedAt = 0L
    private var lastResetAtMs = 0L
    private val handler = Handler(Looper.getMainLooper())

    val savedSsid: String
        get() = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(PREF_SSID, "") ?: ""

    val savedPassword: String
        get() = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(PREF_PASSWORD, "") ?: ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        connectivityManager = getSystemService(ConnectivityManager::class.java)

        setContent {
            val highContrastColors = darkColorScheme(
                primary = Color(0xFF00E5FF),
                onPrimary = Color(0xFF001014),
                secondary = Color(0xFFFFD740),
                onSecondary = Color(0xFF171300),
                background = Color.Black,
                onBackground = Color.White,
                surface = Color(0xFF101010),
                onSurface = Color.White,
                surfaceVariant = Color(0xFF292929),
                onSurfaceVariant = Color(0xFFE6E6E6),
                outline = Color(0xFFBDBDBD)
            )
            MaterialTheme(colorScheme = highContrastColors) {
                Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
                    CameraScreen(
                        status = statusText.value,
                        player = playerState.value,
                        mirrored = mirrorState.value,
                        initialSsid = savedSsid,
                        initialPassword = savedPassword,
                        onConnect = { ssid, password -> saveAndConnect(ssid, password) },
                        onReset = { resetStream() },
                        onMirrorChanged = { mirrorState.value = it }
                    )
                }
            }
        }
    }

    private fun saveAndConnect(ssid: String, password: String) {
        val cleanSsid = ssid.trim()
        if (cleanSsid.isEmpty()) {
            statusText.value = "Önce kamera Wi-Fi ağ adını (SSID) girin."
            return
        }
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(PREF_SSID, cleanSsid)
            .putString(PREF_PASSWORD, password)
            .apply()
        connectToCameraWifi(cleanSsid, password)
    }

    fun showStatus(message: String) { statusText.value = message }

    fun hasRequiredWifiPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    fun missingWifiPermissions(): Array<String> {
        val permission = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
        return if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            emptyArray()
        } else {
            arrayOf(permission)
        }
    }

    fun connectToCameraWifi(ssid: String, password: String) {
        if (!hasRequiredWifiPermission()) {
            statusText.value = "Wi-Fi izni gerekli. İzin verip tekrar deneyin."
            return
        }
        if (ssid.isBlank()) {
            statusText.value = "Wi-Fi SSID boş olamaz."
            return
        }
        try {
            networkCallback?.let {
                runCatching { connectivityManager.unregisterNetworkCallback(it) }
            }
            networkBound = false
            activeNetwork = null
            connectivityManager.bindProcessToNetwork(null)

            val specifierBuilder = WifiNetworkSpecifier.Builder().setSsid(ssid)
            if (password.isNotEmpty()) {
                if (password.length < 8) {
                    statusText.value = "Wi-Fi şifresi 8 karakterden kısa. Şifreyi kontrol edin."
                    return
                }
                specifierBuilder.setWpa2Passphrase(password)
            }

            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(specifierBuilder.build())
                .build()

            statusText.value = "Kamera Wi-Fi ağı isteniyor: $ssid"
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    activeNetwork = network
                    networkBound = connectivityManager.bindProcessToNetwork(network)
                    runOnUiThread {
                        if (networkBound) {
                            statusText.value = "Kamera Wi-Fi ağına bağlandı. RTSP açılıyor…"
                            resetStream()
                        } else {
                            statusText.value = "Wi-Fi bulundu ancak ağa bağlanılamadı."
                        }
                    }
                }

                override fun onLost(network: Network) {
                    if (activeNetwork == network) {
                        activeNetwork = null
                        networkBound = false
                        connectivityManager.bindProcessToNetwork(null)
                        runOnUiThread {
                            statusText.value = "Kamera Wi-Fi bağlantısı kesildi. Yeniden bağlanma deneniyor…"
                        }
                        handler.postDelayed({
                            if (!networkBound && !isFinishing) {
                                connectToCameraWifi(savedSsid, savedPassword)
                            }
                        }, 3000)
                    }
                }

                override fun onUnavailable() {
                    networkBound = false
                    runOnUiThread {
                        statusText.value = "Kamera Wi-Fi ağına bağlanılamadı. Android izin penceresini kontrol edin."
                    }
                }
            }
            networkCallback = callback
            connectivityManager.requestNetwork(request, callback)
        } catch (error: Exception) {
            statusText.value = "Wi-Fi bağlantı hatası: ${error.message ?: "bilinmeyen hata"}"
        }
    }

    private fun ensurePlayer(): ExoPlayer {
        playerState.value?.let { return it }
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(250, 600, 250, 250)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
        val exoPlayer = ExoPlayer.Builder(this)
            .setLoadControl(loadControl)
            .build()

        exoPlayer.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        statusText.value = "Görüntü yükleniyor…"
                        if (bufferingStartedAt == 0L) {
                            bufferingStartedAt = SystemClock.elapsedRealtime()
                            handler.removeCallbacks(bufferWatchdog)
                            handler.postDelayed(bufferWatchdog, 4000)
                        }
                    }
                    Player.STATE_READY -> {
                        bufferingStartedAt = 0L
                        handler.removeCallbacks(bufferWatchdog)
                        statusText.value = "Arka kamera yayını aktif."
                    }
                    Player.STATE_ENDED -> {
                        if (!resettingPlayer) scheduleStreamRetry("Yayın sona erdi")
                    }
                    Player.STATE_IDLE -> {
                        if (!resettingPlayer && networkBound && SystemClock.elapsedRealtime() - lastResetAtMs > 3000L) scheduleStreamRetry("Yayın durdu")
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                statusText.value = "RTSP hatası: ${error.errorCodeName}"
                scheduleStreamRetry("RTSP bağlantısı yenileniyor")
            }
        })
        playerState.value = exoPlayer
        return exoPlayer
    }

    private val bufferWatchdog = Runnable {
        val current = playerState.value
        if (current?.playbackState == Player.STATE_BUFFERING &&
            bufferingStartedAt > 0L &&
            SystemClock.elapsedRealtime() - bufferingStartedAt >= 4000L
        ) {
            scheduleStreamRetry("Görüntü 4 saniyeden uzun süredir bekliyor")
        }
    }

    private fun scheduleStreamRetry(reason: String) {
        if (!networkBound || retryScheduled) return
        retryScheduled = true
        statusText.value = "$reason — otomatik yeniden deneme…"
        handler.postDelayed({
            retryScheduled = false
            if (networkBound) resetStream()
        }, 1800)
    }

    fun resetStream() {
        if (!networkBound) {
            statusText.value = "Önce kamera Wi-Fi ağına bağlanın."
            return
        }
        try {
            val exo = ensurePlayer()
            resettingPlayer = true
            lastResetAtMs = SystemClock.elapsedRealtime()
            bufferingStartedAt = 0L
            handler.removeCallbacks(bufferWatchdog)
            exo.stop()
            exo.clearMediaItems()
            val mediaItem = MediaItem.fromUri(STREAM_URL)
            val source = RtspMediaSource.Factory().createMediaSource(mediaItem)
            exo.setMediaSource(source)
            exo.prepare()
            exo.play()
            resettingPlayer = false
            statusText.value = "Arka kamera RTSP akışı açılıyor…"
        } catch (error: Exception) {
            resettingPlayer = false
            statusText.value = "Yayın başlatılamadı: ${error.message ?: "hata"}"
            scheduleStreamRetry("Yayın tekrar deneniyor")
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        networkCallback?.let { runCatching { connectivityManager.unregisterNetworkCallback(it) } }
        connectivityManager.bindProcessToNetwork(null)
        playerState.value?.release()
        playerState.value = null
        super.onDestroy()
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun CameraScreen(
    status: String,
    player: ExoPlayer?,
    mirrored: Boolean,
    initialSsid: String,
    initialPassword: String,
    onConnect: (String, String) -> Unit,
    onReset: () -> Unit,
    onMirrorChanged: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val activity = context as MainActivity
    var ssid by remember { mutableStateOf(initialSsid) }
    var password by remember { mutableStateOf(initialPassword) }
    var controlsExpanded by remember { mutableStateOf(true) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result.values.all { it }) {
            onConnect(ssid, password)
        } else {
            activity.showStatus("Wi-Fi izni verilmedi. Android uygulama ayarlarından izin verip tekrar deneyin.")
        }
    }

    fun connectWithPermission() {
        val missing = activity.missingWifiPermissions()
        if (missing.isEmpty()) {
            onConnect(ssid, password)
        } else {
            permissionLauncher.launch(missing)
        }
    }

    LaunchedEffect(Unit) {
        if (initialSsid.isNotBlank()) connectWithPermission()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("A800SE • ARKA KAMERA", color = Color.White, style = MaterialTheme.typography.titleMedium)
            Text("RTSP / DÜŞÜK GECİKME", color = Color(0xFF00E5FF), style = MaterialTheme.typography.labelMedium)
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color.Black, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (player != null) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { viewContext ->
                        (android.view.LayoutInflater.from(viewContext)
                            .inflate(com.aldanmaz.a800setest.R.layout.player_view, null) as PlayerView).apply {
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            setBackgroundColor(android.graphics.Color.BLACK)
                            this.player = player
                            videoSurfaceView?.scaleX = if (mirrored) -1f else 1f
                        }
                    },
                    update = { view ->
                        view.player = player
                        view.videoSurfaceView?.scaleX = if (mirrored) -1f else 1f
                    }
                )
            } else {
                Text("Kamera görüntüsü burada görünecek", color = Color.LightGray)
            }
        }

        Text(status, color = Color.White, style = MaterialTheme.typography.bodySmall)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(onClick = onReset, modifier = Modifier.weight(1f)) {
                Text("Yayını Sıfırla")
            }
            OutlinedButton(onClick = { controlsExpanded = !controlsExpanded }) {
                Text(if (controlsExpanded) "Kontrolleri Gizle" else "Kontrolleri Göster")
            }
        }

        AnimatedVisibility(visible = controlsExpanded) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = ssid,
                    onValueChange = { ssid = it },
                    label = { Text("70mai Wi-Fi SSID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedContainerColor = Color(0xFF202020),
                        unfocusedContainerColor = Color(0xFF202020),
                        focusedBorderColor = Color(0xFF00E5FF),
                        unfocusedBorderColor = Color(0xFFBDBDBD),
                        focusedLabelColor = Color(0xFF00E5FF),
                        unfocusedLabelColor = Color.White,
                        cursorColor = Color(0xFFFFD740)
                    )
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Wi-Fi şifresi (açık ağ ise boş bırakın)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedContainerColor = Color(0xFF202020),
                        unfocusedContainerColor = Color(0xFF202020),
                        focusedBorderColor = Color(0xFF00E5FF),
                        unfocusedBorderColor = Color(0xFFBDBDBD),
                        focusedLabelColor = Color(0xFF00E5FF),
                        unfocusedLabelColor = Color.White,
                        cursorColor = Color(0xFFFFD740)
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = mirrored, onCheckedChange = onMirrorChanged)
                        Text("Ayna modu", color = Color.White)
                    }
                    Button(onClick = { connectWithPermission() }) {
                        Text("Kaydet ve Bağlan")
                    }
                }
                Text(
                    "Not: Android, kamera Wi-Fi ağına ilk bağlantıda sistem onayı isteyebilir.",
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}
