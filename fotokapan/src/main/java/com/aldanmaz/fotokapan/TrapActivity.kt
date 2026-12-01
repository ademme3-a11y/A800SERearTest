package com.aldanmaz.fotokapan

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Display
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.runtime.mutableStateOf
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlin.concurrent.thread

/**
 * Tek ekranlı arayüzün kabuğu. Kamerayı [TrapService] yönetir; bu sınıf yalnızca ayarları,
 * izin/yetki akışlarını ve önizleme yüzeyini servise bağlar. Arayüz [TrapApp] içindedir.
 */
class TrapActivity : ComponentActivity() {

    private lateinit var settings: TrapSettings
    private lateinit var lock: PinLock
    private val recordsUnlocked = mutableStateOf(false)
    private lateinit var previewView: PreviewView
    private val driveMessage = mutableStateOf("")
    private val telegramMessage = mutableStateOf("")
    private val telegramChatId = mutableStateOf(0L)

    private var previewWanted = false
    private var started = false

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
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        settings = TrapSettings(this)
        lock = PinLock(this)
        driveMessage.value = if (settings.driveConnected) "Drive bağlı." else "Drive bağlı değil."
        telegramChatId.value = settings.telegramChatId
        telegramMessage.value = if (settings.telegramChatId != 0L) "Sohbet bağlı." else "Sohbet bağlı değil."

        previewView = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
            setBackgroundColor(android.graphics.Color.BLACK)
        }

        setContent {
            FotokapanTheme {
                TrapApp(
                    settings = settings,
                    lock = lock,
                    recordsUnlocked = recordsUnlocked.value,
                    onRecordsUnlockedChange = { recordsUnlocked.value = it },
                    previewView = previewView,
                    driveMessage = driveMessage.value,
                    telegramMessage = telegramMessage.value,
                    telegramChatId = telegramChatId.value,
                    onStart = { TrapService.start(this) },
                    onStop = { TrapService.stop(this) },
                    onPreviewWanted = { wanted ->
                        previewWanted = wanted
                        applyPreview()
                    },
                    onBatterySettings = { openBatteryExemption() },
                    onConnectDrive = { connectDrive() },
                    onFindChat = { findTelegramChat() },
                    onTelegramTest = { sendTelegramTest() }
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        started = true
        applyPreview()
    }

    override fun onStop() {
        started = false
        recordsUnlocked.value = false // arka plana giderken Kayıtlar yeniden kilitlenir
        applyPreview() // ekran kapanırken/arka plana giderken önizleme akışını durdur
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyPreview() // yeni ekran yönüne göre önizlemeyi döndür
    }

    /** Önizleme yalnızca istenirken ve ekran görünürken servis kamerasına bağlanır. */
    private fun applyPreview() {
        val provider = if (previewWanted && started) previewView.surfaceProvider else null
        PreviewHub.attach(provider, displayRotation())
    }

    private fun displayRotation(): Int =
        getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
            ?.rotation
            ?: Surface.ROTATION_0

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

    /** Kullanıcı bota bir mesaj (ör. /start) yazdıktan sonra o sohbetin id'sini bulur. */
    private fun findTelegramChat() {
        val token = settings.telegramToken
        if (token.isBlank()) {
            telegramMessage.value = "Önce bot token'ını yapıştır."
            return
        }
        telegramMessage.value = "Aranıyor…"
        thread {
            val bot = TelegramBot(token)
            val message = try {
                val update = bot.getUpdates(0, 0).lastOrNull { it.chatId != 0L }
                if (update == null) {
                    "Mesaj bulunamadı. Telegram'da botuna /start yazıp tekrar dene."
                } else {
                    settings.telegramChatId = update.chatId
                    runOnUiThread { telegramChatId.value = update.chatId }
                    "Sohbet bağlandı."
                }
            } catch (e: Exception) {
                "Bulunamadı: ${bot.safeMessage(e)}"
            }
            runOnUiThread { telegramMessage.value = message }
        }
    }

    private fun sendTelegramTest() {
        val token = settings.telegramToken
        val chat = settings.telegramChatId
        if (token.isBlank() || chat == 0L) {
            telegramMessage.value = "Önce token gir ve Chat ID'yi bul."
            return
        }
        telegramMessage.value = "Gönderiliyor…"
        thread {
            val bot = TelegramBot(token)
            val message = try {
                bot.sendMessage(chat, "Fotokapan bağlantı testi ✓")
                "Test mesajı gönderildi."
            } catch (e: Exception) {
                "Gönderilemedi: ${bot.safeMessage(e)}"
            }
            runOnUiThread { telegramMessage.value = message }
        }
    }

    private fun openBatteryExemption() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) return // zaten muaf
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }.onFailure {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }
}
