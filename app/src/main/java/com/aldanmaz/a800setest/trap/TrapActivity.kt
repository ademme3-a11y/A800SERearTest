package com.aldanmaz.a800setest.trap

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlin.math.roundToInt

class TrapActivity : ComponentActivity() {

    private lateinit var settings: TrapSettings
    private val driveMessage = mutableStateOf("")

    private val driveConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            runCatching {
                Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(result.data)
            }.onSuccess {
                settings.driveConnected = true
                driveMessage.value = "Drive bağlı."
            }.onFailure {
                driveMessage.value = "Drive izni alınamadı: ${it.message}"
            }
        } else {
            driveMessage.value = "Drive izni verilmedi."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = TrapSettings(this)
        driveMessage.value = if (settings.driveConnected) "Drive bağlı." else "Drive bağlı değil."

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF00E5FF),
                    onPrimary = Color(0xFF001014),
                    background = Color.Black,
                    onBackground = Color.White,
                    surface = Color(0xFF101010),
                    onSurface = Color.White
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
                    TrapScreen(
                        settings = settings,
                        driveMessage = driveMessage.value,
                        onStart = { TrapService.start(this) },
                        onStop = { TrapService.stop(this) },
                        onBatterySettings = { openBatteryExemption() },
                        onConnectDrive = { connectDrive() }
                    )
                }
            }
        }
    }

    private fun connectDrive() {
        driveMessage.value = "Drive yetkisi isteniyor…"
        val request = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DriveUploader.SCOPE)))
            .build()
        Identity.getAuthorizationClient(this).authorize(request)
            .addOnSuccessListener { result ->
                val sender = result.pendingIntent?.intentSender
                if (result.hasResolution() && sender != null) {
                    driveConsentLauncher.launch(IntentSenderRequest.Builder(sender).build())
                } else {
                    settings.driveConnected = true
                    driveMessage.value = "Drive bağlı."
                }
            }
            .addOnFailureListener {
                driveMessage.value = "Drive'a bağlanılamadı: ${it.message}"
            }
    }

    private fun openBatteryExemption() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) return
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }.onFailure {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }
}

@Composable
private fun TrapScreen(
    settings: TrapSettings,
    driveMessage: String,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onBatterySettings: () -> Unit,
    onConnectDrive: () -> Unit
) {
    val state by TrapState.state.collectAsState()
    var sensitivity by remember { mutableFloatStateOf(settings.sensitivity.toFloat()) }
    var cooldown by remember { mutableFloatStateOf(settings.cooldownSeconds.toFloat()) }
    var front by remember { mutableStateOf(settings.useFrontCamera) }
    var night by remember { mutableStateOf(settings.nightMode) }
    var flash by remember { mutableStateOf(settings.flash) }
    var captureMode by remember { mutableStateOf(settings.captureMode) }
    var driveUpload by remember { mutableStateOf(settings.driveUpload) }
    var permissionMessage by remember { mutableStateOf<String?>(null) }
    val locked = state.running

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result[Manifest.permission.CAMERA] == true) {
            permissionMessage = null
            onStart()
        } else {
            permissionMessage = "Kamera izni gerekli. Android uygulama ayarlarından izin verin."
        }
    }

    fun startWithPermissions() {
        val needed = buildList {
            add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(needed.toTypedArray())
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Fotokapan", style = MaterialTheme.typography.headlineMedium, color = Color.White)

        Text(
            if (state.running) "● NÖBETTE" else "○ Kapalı",
            color = if (state.running) Color(0xFF00E676) else Color(0xFFBDBDBD),
            style = MaterialTheme.typography.titleMedium
        )
        Text(state.lastEvent, color = Color.White)
        Text("Kayıt sayısı: ${state.captureCount}", color = Color.White)
        if (state.driveStatus.isNotBlank()) {
            Text(state.driveStatus, color = Color(0xFF80DEEA), style = MaterialTheme.typography.bodySmall)
        }
        permissionMessage?.let { Text(it, color = Color(0xFFFFD740)) }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { startWithPermissions() },
                enabled = !state.running,
                modifier = Modifier.weight(1f)
            ) { Text("Başlat") }
            OutlinedButton(
                onClick = onStop,
                enabled = state.running,
                modifier = Modifier.weight(1f)
            ) { Text("Durdur") }
        }

        Text("Hareket olunca", color = Color.White)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            CaptureOption.entries.forEach { option ->
                FilterChip(
                    selected = captureMode == option,
                    onClick = {
                        captureMode = option
                        settings.captureMode = option
                    },
                    enabled = !locked,
                    label = { Text(option.label) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Text("Flaş", color = Color.White)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            FlashOption.entries.forEach { option ->
                FilterChip(
                    selected = flash == option,
                    onClick = {
                        flash = option
                        settings.flash = option
                    },
                    enabled = !locked,
                    label = { Text(option.label) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
        Text(
            "Oto: karanlıkta yanar • Açık: her kayıtta • Sürekli: nöbet boyunca açık kalır (pil ve ısınma artar)",
            color = Color(0xFFBDBDBD),
            style = MaterialTheme.typography.bodySmall
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Gece modu", color = Color.White)
            Switch(
                checked = night,
                onCheckedChange = {
                    night = it
                    settings.nightMode = it
                },
                enabled = !locked
            )
        }
        Text(
            "Pozlamayı yükseltir ve gürültüye karşı daha toleranslı algılar. Kızılötesi değildir; " +
                "tam karanlıkta flaş ile birlikte kullanın.",
            color = Color(0xFFBDBDBD),
            style = MaterialTheme.typography.bodySmall
        )

        Text("Hassasiyet: ${sensitivity.roundToInt()} / 10", color = Color.White)
        Slider(
            value = sensitivity,
            onValueChange = { sensitivity = it },
            onValueChangeFinished = { settings.sensitivity = sensitivity.roundToInt() },
            valueRange = 1f..10f,
            steps = 8,
            enabled = !locked
        )

        Text("Kayıtlar arası bekleme: ${cooldown.roundToInt()} sn", color = Color.White)
        Slider(
            value = cooldown,
            onValueChange = { cooldown = it },
            onValueChangeFinished = { settings.cooldownSeconds = cooldown.roundToInt() },
            valueRange = 2f..60f,
            enabled = !locked
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Ön kamerayı kullan", color = Color.White)
            Switch(
                checked = front,
                onCheckedChange = {
                    front = it
                    settings.useFrontCamera = it
                },
                enabled = !locked
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Google Drive'a yükle", color = Color.White)
            Switch(
                checked = driveUpload,
                onCheckedChange = {
                    driveUpload = it
                    settings.driveUpload = it
                },
                enabled = !locked
            )
        }
        Text(driveMessage, color = Color(0xFFBDBDBD), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(
            onClick = onConnectDrive,
            enabled = !locked,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Drive'a bağlan") }

        OutlinedButton(onClick = onBatterySettings, modifier = Modifier.fillMaxWidth()) {
            Text("Pil optimizasyonunu kapat (önerilir)")
        }

        Text(
            "Ayarlar nöbet sırasında kilitlidir; değiştirmek için önce durdurun. " +
                "Kayıtlar galeride Pictures/Fotokapan ve Movies/Fotokapan klasörlerine düşer. " +
                "Telefonu şarjda tutun ve kamerayı görüş alanına sabitleyin.",
            color = Color(0xFFBDBDBD),
            style = MaterialTheme.typography.bodySmall
        )
    }
}
