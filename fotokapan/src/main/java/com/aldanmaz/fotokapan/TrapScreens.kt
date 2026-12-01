package com.aldanmaz.fotokapan

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.ThumbnailUtils
import android.os.Build
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Uygulamanın tek ekranı. Üstte başlık + Başlat/Durdur, altında üç sekme:
 * Nöbet (önizleme + durum), Ayarlar, Kayıtlar. Yatay modda içerik iki sütuna bölünür.
 */
@Composable
fun TrapApp(
    settings: TrapSettings,
    lock: PinLock,
    recordsUnlocked: Boolean,
    onRecordsUnlockedChange: (Boolean) -> Unit,
    previewView: PreviewView,
    driveMessage: String,
    telegramMessage: String,
    telegramChatId: Long,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onPreviewWanted: (Boolean) -> Unit,
    onBatterySettings: () -> Unit,
    onConnectDrive: () -> Unit,
    onFindChat: () -> Unit,
    onTelegramTest: () -> Unit
) {
    val state by TrapState.state.collectAsState()
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var tab by rememberSaveable { mutableStateOf(0) }
    var previewOn by remember { mutableStateOf(settings.showPreview) }
    var permissionMessage by remember { mutableStateOf<String?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        if (result[Manifest.permission.CAMERA] == true) {
            permissionMessage = if (result[Manifest.permission.RECORD_AUDIO] == false) {
                "Mikrofon izni verilmedi: videolar sessiz kaydedilecek."
            } else {
                null
            }
            onStart()
        } else {
            permissionMessage = "Kamera izni gerekli. Android uygulama ayarlarından izin verin."
        }
    }
    val startWithPermissions: () -> Unit = {
        val needed = buildList {
            add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (settings.videoAudio && settings.captureMode == CaptureOption.VIDEO) {
                add(Manifest.permission.RECORD_AUDIO)
            }
        }
        permissionLauncher.launch(needed.toTypedArray())
    }

    // Önizleme yalnızca görünürken ve nöbet çalışırken akar; aksi halde kamera yine çalışır ama
    // ekrana görüntü gönderilmez.
    val previewVisible = previewOn && state.running && tab == 0 && state.previewAvailable
    DisposableEffect(previewVisible) {
        onPreviewWanted(previewVisible)
        onDispose { onPreviewWanted(false) }
    }

    // Kayıtlar sekmesinden ayrılınca yeniden kilitlenir.
    LaunchedEffect(tab) { if (tab != 2) onRecordsUnlockedChange(false) }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(modifier = Modifier.fillMaxSize().safeDrawingPadding()) {
            Header(running = state.running, onStart = startWithPermissions, onStop = onStop)
            permissionMessage?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = ScreenPadding, vertical = 4.dp)
                )
            }
            TabRow(
                selectedTabIndex = tab,
                containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.primary
            ) {
                listOf("Nöbet", "Ayarlar", "Kayıtlar").forEachIndexed { index, title ->
                    Tab(
                        selected = tab == index,
                        onClick = { tab = index },
                        text = { Text(title) },
                        selectedContentColor = MaterialTheme.colorScheme.primary,
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    0 -> LiveTab(
                        state = state,
                        settings = settings,
                        previewView = previewView,
                        landscape = landscape,
                        previewOn = previewOn,
                        previewVisible = previewVisible,
                        onPreviewChange = {
                            previewOn = it
                            settings.showPreview = it
                        }
                    )
                    1 -> SettingsTab(
                        landscape = landscape,
                        locked = state.running,
                        settings = settings,
                        lock = lock,
                        driveMessage = driveMessage,
                        telegramMessage = telegramMessage,
                        telegramChatId = telegramChatId,
                        onBatterySettings = onBatterySettings,
                        onConnectDrive = onConnectDrive,
                        onFindChat = onFindChat,
                        onTelegramTest = onTelegramTest
                    )
                    else -> RecordsTab(
                        state = state,
                        lock = lock,
                        unlocked = recordsUnlocked,
                        onUnlock = { onRecordsUnlockedChange(true) }
                    )
                }
            }
        }
    }
}

@Composable
private fun Header(running: Boolean, onStart: () -> Unit, onStop: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = ScreenPadding, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "Fotokapan",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            StatusPill(running = running)
        }
        if (running) {
            OutlinedButton(onClick = onStop) { Text("Durdur") }
        } else {
            Button(onClick = onStart) { Text("Başlat") }
        }
    }
}

// -------------------------------------------------------------------------------------------
// Nöbet sekmesi
// -------------------------------------------------------------------------------------------

@Composable
private fun LiveTab(
    state: TrapState.Snapshot,
    settings: TrapSettings,
    previewView: PreviewView,
    landscape: Boolean,
    previewOn: Boolean,
    previewVisible: Boolean,
    onPreviewChange: (Boolean) -> Unit
) {
    if (landscape) {
        Row(
            modifier = Modifier.fillMaxSize().padding(ScreenPadding),
            horizontalArrangement = Arrangement.spacedBy(CardSpacing)
        ) {
            PreviewCard(
                modifier = Modifier.weight(1.3f),
                fill = true,
                state = state,
                previewOn = previewOn,
                previewVisible = previewVisible,
                previewView = previewView,
                onPreviewChange = onPreviewChange
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(CardSpacing)
            ) {
                StatusCard(state = state, settings = settings)
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(CardSpacing)
        ) {
            PreviewCard(
                modifier = Modifier,
                fill = false,
                state = state,
                previewOn = previewOn,
                previewVisible = previewVisible,
                previewView = previewView,
                onPreviewChange = onPreviewChange
            )
            StatusCard(state = state, settings = settings)
        }
    }
}

@Composable
private fun PreviewCard(
    modifier: Modifier,
    fill: Boolean,
    state: TrapState.Snapshot,
    previewOn: Boolean,
    previewVisible: Boolean,
    previewView: PreviewView,
    onPreviewChange: (Boolean) -> Unit
) {
    SectionCard(
        title = "Kamera",
        modifier = modifier,
        fillHeight = fill,
        info = "Önizleme yalnızca uygulama ekranı açıkken ve nöbet çalışırken görünür. " +
            "Kapalıyken pil ve ısınma biraz azalır. Ekran kilitlenince önizleme otomatik durur, " +
            "nöbet kesintisiz devam eder."
    ) {
        SwitchRow(label = "Önizlemeyi göster", checked = previewOn, onCheckedChange = onPreviewChange)
        val message = when {
            !previewOn -> "Önizleme kapalı."
            !state.running -> "Nöbeti başlatınca kamera görüntüsü burada görünür."
            !state.previewAvailable -> "Bu cihazda önizleme bu modla birlikte açılamadı."
            else -> "Önizleme başlıyor…"
        }
        val boxModifier = if (fill) {
            Modifier.fillMaxWidth().weight(1f)
        } else {
            Modifier.fillMaxWidth().aspectRatio(4f / 3f)
        }
        PreviewBox(modifier = boxModifier, visible = previewVisible, message = message, previewView = previewView)
    }
}

@Composable
private fun PreviewBox(modifier: Modifier, visible: Boolean, message: String, previewView: PreviewView) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(Color.Black)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        contentAlignment = Alignment.Center
    ) {
        if (visible) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { _ ->
                    // Yatay/dikey geçişte eski taşıyıcıdan ayır: bir görünüm aynı anda tek ebeveyne bağlanabilir.
                    (previewView.parent as? ViewGroup)?.removeView(previewView)
                    previewView
                }
            )
        } else {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(16.dp)
            )
        }
    }
}

@Composable
private fun StatusCard(state: TrapState.Snapshot, settings: TrapSettings) {
    SectionCard(
        title = "Durum",
        info = "Son olay, bu oturumdaki kayıt sayısı ve gönderim durumları burada görünür. " +
            "Kayıtların kendisi \"Kayıtlar\" sekmesindedir."
    ) {
        Text(text = state.lastEvent, style = MaterialTheme.typography.bodyLarge)
        KeyValue("Bu oturumdaki kayıt", state.captureCount.toString())
        KeyValue(
            "Mod",
            settings.captureMode.label +
                (if (settings.captureMode == CaptureOption.VIDEO && settings.videoAudio) " + ses" else "") +
                if (settings.nightMode) " + gece" else ""
        )
        KeyValue("Kamera", if (settings.useFrontCamera) "Ön" else "Arka")
        KeyValue("Flaş", settings.flash.label)
        if (state.cameraNote.isNotBlank()) Hint(state.cameraNote, color = MaterialTheme.colorScheme.error)
        if (state.driveStatus.isNotBlank()) Hint(state.driveStatus)
        if (state.telegramStatus.isNotBlank()) Hint(state.telegramStatus)
    }
}

// -------------------------------------------------------------------------------------------
// Ayarlar sekmesi
// -------------------------------------------------------------------------------------------

@Composable
private fun SettingsTab(
    landscape: Boolean,
    locked: Boolean,
    settings: TrapSettings,
    lock: PinLock,
    driveMessage: String,
    telegramMessage: String,
    telegramChatId: Long,
    onBatterySettings: () -> Unit,
    onConnectDrive: () -> Unit,
    onFindChat: () -> Unit,
    onTelegramTest: () -> Unit
) {
    var showPasswordDialog by remember { mutableStateOf(false) }
    var passwordNote by remember { mutableStateOf("") }
    var captureMode by remember { mutableStateOf(settings.captureMode) }
    var flash by remember { mutableStateOf(settings.flash) }
    var night by remember { mutableStateOf(settings.nightMode) }
    var audio by remember { mutableStateOf(settings.videoAudio) }
    var exposure by remember { mutableFloatStateOf(settings.exposureEv) }
    var front by remember { mutableStateOf(settings.useFrontCamera) }
    var sensitivity by remember { mutableFloatStateOf(settings.sensitivity.toFloat()) }
    var cooldown by remember { mutableFloatStateOf(settings.cooldownSeconds.toFloat()) }
    var notify by remember { mutableStateOf(settings.notifyOnMotion) }
    var tgToken by remember { mutableStateOf(settings.telegramToken) }
    var tgSend by remember { mutableStateOf(settings.telegramSend) }
    var tgCommands by remember { mutableStateOf(settings.telegramCommands) }
    var driveUpload by remember { mutableStateOf(settings.driveUpload) }

    TwoPane(
        landscape = landscape,
        left = {
            if (locked) {
                Hint(
                    "Nöbet sürerken ayarlar kilitli. Değiştirmek için önce Durdur'a bas.",
                    color = MaterialTheme.colorScheme.secondary
                )
            }
            SectionCard(
                title = "Kayıt",
                info = "Hareket algılanınca fotoğraf çekilir ya da 10 saniyelik video (720p) kaydedilir. " +
                    "Kayıtlar galeride görünmez; yalnızca \"Kayıtlar\" sekmesinden açılır."
            ) {
                FieldLabel("Hareket olunca")
                ChoiceChips(
                    options = CaptureOption.entries.toList(),
                    selected = captureMode,
                    label = { it.label },
                    onSelect = {
                        captureMode = it
                        settings.captureMode = it
                    },
                    enabled = !locked
                )
                FieldLabel(
                    "Flaş",
                    info = "Oto: ortam karanlıksa yanar. Açık: her kayıtta yanar. Sürekli: nöbet boyunca " +
                        "açık kalır (pil ve ısınmayı artırır). Videoda flaş kayıt süresince yanar. " +
                        "Ön kamerada flaş yoktur."
                )
                ChoiceChips(
                    options = FlashOption.entries.toList(),
                    selected = flash,
                    label = { it.label },
                    onSelect = {
                        flash = it
                        settings.flash = it
                    },
                    enabled = !locked
                )
                SliderRow(
                    label = "Parlaklık",
                    valueText = String.format(Locale.US, "%+.1f EV", exposure),
                    value = exposure,
                    onValueChange = { exposure = it },
                    onFinished = {
                        exposure = (exposure * 2f).roundToInt() / 2f
                        settings.exposureEv = exposure
                    },
                    range = -3f..3f,
                    steps = 11,
                    enabled = !locked,
                    info = "Görüntü çok parlaksa eksiye, karanlıksa artıya çek. 0 kameranın otomatik ayarıdır. " +
                        "Flaş \"Açık\" ise her kayıtta yanar; yakın çekimde görüntüyü patlatabilir, " +
                        "bu durumda \"Oto\" ya da \"Kapalı\" dene."
                )
                SwitchRow(
                    label = "Gece modu",
                    checked = night,
                    onCheckedChange = {
                        night = it
                        settings.nightMode = it
                    },
                    enabled = !locked,
                    info = "Ortam karanlık olduğunda pozlamayı otomatik yükseltir, aydınlanınca geri alır; " +
                        "algılamada gürültüye karşı da daha toleranslı çalışır. " +
                        "Kızılötesi değildir: tam karanlıkta flaşla birlikte kullan."
                )
                SwitchRow(
                    label = "Videoda ses kaydet",
                    checked = audio,
                    onCheckedChange = {
                        audio = it
                        settings.videoAudio = it
                    },
                    enabled = !locked,
                    info = "Yalnızca video modunda geçerlidir. Açıksan Başlat'a basınca mikrofon izni istenir; " +
                        "izin verilmezse video sessiz kaydedilir. Ekran kilitliyken mikrofon erişimi cihaza " +
                        "göre kısıtlanabilir (ses boş çıkabilir). Rüzgâr ve yaprak sesi kaydı kirletebilir."
                )
                SwitchRow(
                    label = "Ön kamerayı kullan",
                    checked = front,
                    onCheckedChange = {
                        front = it
                        settings.useFrontCamera = it
                    },
                    enabled = !locked
                )
            }
            SectionCard(title = "Algılama") {
                SliderRow(
                    label = "Hassasiyet",
                    valueText = "${sensitivity.roundToInt()} / 10",
                    value = sensitivity,
                    onValueChange = { sensitivity = it },
                    onFinished = { settings.sensitivity = sensitivity.roundToInt() },
                    range = 1f..10f,
                    steps = 8,
                    enabled = !locked,
                    info = "Yüksek değer küçük hareketlerde de tetikler (böcek, yaprak, gölge yanlış alarm " +
                        "verebilir). Düşük değer yalnızca büyük hareketleri yakalar."
                )
                SliderRow(
                    label = "Kayıtlar arası bekleme",
                    valueText = "${cooldown.roundToInt()} sn",
                    value = cooldown,
                    onValueChange = { cooldown = it },
                    onFinished = { settings.cooldownSeconds = cooldown.roundToInt() },
                    range = 2f..60f,
                    enabled = !locked,
                    info = "Bir kayıttan sonra yenisi için beklenen en kısa süre. Sayım kayıt bittiğinde başlar."
                )
            }
            SectionCard(
                title = "Sistem",
                info = "Ekran kilitliyken çalışması için:\n" +
                    "1) Başlat'a ekran açıkken bas.\n" +
                    "2) Pil optimizasyonunu kapat.\n" +
                    "3) Samsung: Ayarlar → Pil → Arka plan kullanım sınırları → \"Hiç uyumayan uygulamalar\" " +
                    "listesine Fotokapan'ı ekle.\n" +
                    "4) Telefonu şarjda tut.\n\n" +
                    "Kilit ekranında kamera erişimi cihaza göre kısıtlanabilir; akış durursa uygulama " +
                    "kamerayı otomatik yeniden bağlamayı dener ve durumu Nöbet sekmesinde yazar."
            ) {
                OutlinedButton(onClick = onBatterySettings, modifier = Modifier.fillMaxWidth()) {
                    Text("Pil optimizasyonunu kapat")
                }
                OutlinedButton(
                    onClick = { showPasswordDialog = true },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (lock.isSet()) "Kayıt şifresini değiştir" else "Kayıt şifresi belirle") }
                if (passwordNote.isNotBlank()) Hint(passwordNote)
                SwitchRow(
                    label = "Hareket bildirimi (sessiz)",
                    checked = notify,
                    onCheckedChange = {
                        notify = it
                        settings.notifyOnMotion = it
                    },
                    info = "Hareket olunca telefonda sessiz bir bildirim gösterir (ses ve titreşim yok). " +
                        "Kapatırsan yalnızca zorunlu \"Fotokapan çalışıyor\" bildirimi kalır."
                )
            }
        },
        right = {
            SectionCard(
                title = "Telegram",
                info = "BotFather'dan bot oluştur, token'ı yapıştır, botuna /start yaz ve \"Chat ID bul\"a bas. " +
                    "Token telefonda düz metin saklanır; kimseyle paylaşma.\n\n" +
                    "Komutlar: /foto, /canli [sn] [dk], /dur, /video, /flas ac|kapat, /durum, /yardim.\n\n" +
                    "\"Canlı\" gerçek video değil, birkaç saniyede bir yenilenen fotoğraftır. " +
                    "Komutlar yalnızca nöbet çalışırken dinlenir ve yalnızca bağlanan sohbetten kabul edilir."
            ) {
                OutlinedTextField(
                    value = tgToken,
                    onValueChange = {
                        tgToken = it.trim()
                        settings.telegramToken = tgToken
                    },
                    label = { Text("Bot token") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    enabled = !locked,
                    modifier = Modifier.fillMaxWidth()
                )
                Hint(
                    if (telegramChatId != 0L) "Chat ID: $telegramChatId • $telegramMessage" else telegramMessage
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(onClick = onFindChat, enabled = !locked, modifier = Modifier.weight(1f)) {
                        Text("Chat ID bul", maxLines = 1)
                    }
                    OutlinedButton(onClick = onTelegramTest, enabled = !locked, modifier = Modifier.weight(1f)) {
                        Text("Test mesajı", maxLines = 1)
                    }
                }
                SwitchRow(
                    label = "Kayıtları gönder",
                    checked = tgSend,
                    onCheckedChange = {
                        tgSend = it
                        settings.telegramSend = it
                    },
                    enabled = !locked
                )
                SwitchRow(
                    label = "Uzaktan kontrol",
                    checked = tgCommands,
                    onCheckedChange = {
                        tgCommands = it
                        settings.telegramCommands = it
                    },
                    enabled = !locked
                )
            }
            SectionCard(
                title = "Google Drive",
                info = "Kayıtlar Drive'daki \"Fotokapan\" klasörüne yüklenir. Önce Google Cloud'da bir kerelik " +
                    "OAuth kaydı gerekir (adımlar README'de): paket adı com.aldanmaz.fotokapan, " +
                    "SHA-1 9C:B1:2E:25:FC:F8:01:DB:17:0D:89:2B:5F:05:81:0A:47:5D:6F:73. " +
                    "Yalnızca drive.file yetkisi kullanılır; uygulama sadece kendi yüklediği dosyaları görür."
            ) {
                SwitchRow(
                    label = "Drive'a yükle",
                    checked = driveUpload,
                    onCheckedChange = {
                        driveUpload = it
                        settings.driveUpload = it
                    },
                    enabled = !locked
                )
                Hint(driveMessage)
                OutlinedButton(
                    onClick = onConnectDrive,
                    enabled = !locked,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Drive'a bağlan") }
            }
        }
    )

    if (showPasswordDialog) {
        ChangePasswordDialog(
            lock = lock,
            onDismiss = { showPasswordDialog = false },
            onDone = {
                showPasswordDialog = false
                passwordNote = "Kayıt şifresi kaydedildi."
            }
        )
    }
}

// -------------------------------------------------------------------------------------------
// Kayıtlar sekmesi
// -------------------------------------------------------------------------------------------

@Composable
private fun RecordsTab(state: TrapState.Snapshot, lock: PinLock, unlocked: Boolean, onUnlock: () -> Unit) {
    if (unlocked) RecordsContent(state) else LockPane(lock = lock, onUnlock = onUnlock)
}

/** İlk açılışta şifre belirletir, sonraki açılışlarda şifre ister. */
@Composable
private fun LockPane(lock: PinLock, onUnlock: () -> Unit) {
    val scope = rememberCoroutineScope()
    var passwordSet by remember { mutableStateOf(lock.isSet()) }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var lockedMs by remember { mutableStateOf(lock.remainingLockMs()) }
    var showReset by remember { mutableStateOf(false) }
    val context = LocalContext.current

    // Bekleme süresini saniyede bir güncelle.
    LaunchedEffect(lockedMs > 0L) {
        while (lock.remainingLockMs() > 0L) {
            lockedMs = lock.remainingLockMs()
            delay(1000)
        }
        lockedMs = 0L
    }

    fun submit() {
        if (busy) return
        if (!passwordSet) {
            when {
                password.length < 4 -> error = "Şifre en az 4 karakter olmalı."
                password != confirm -> error = "Şifreler aynı değil."
                else -> {
                    busy = true
                    scope.launch {
                        withContext(Dispatchers.Default) { lock.set(password) }
                        busy = false
                        password = ""
                        confirm = ""
                        onUnlock()
                    }
                }
            }
        } else {
            if (lock.remainingLockMs() > 0L) return
            busy = true
            scope.launch {
                val ok = withContext(Dispatchers.Default) { lock.verify(password) }
                busy = false
                if (ok) {
                    password = ""
                    onUnlock()
                } else {
                    lockedMs = lock.remainingLockMs()
                    error = if (lockedMs > 0L) "Çok fazla hatalı deneme." else "Şifre yanlış."
                    password = ""
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .verticalScroll(rememberScrollState())
                .padding(ScreenPadding)
        ) {
            SectionCard(
                title = if (passwordSet) "Kayıtlar kilitli" else "Kayıt şifresi belirle",
                info = "Kayıtlar bu şifreyle korunur. Sekmeden ayrılınca ya da uygulama arka plana gidince " +
                    "yeniden kilitlenir. Art arda 5 yanlış denemeden sonra bekleme süresi başlar.\n\n" +
                    "Şifreni unutursan yalnızca sıfırlayabilirsin; bu durumda tüm kayıtlar silinir.\n\n" +
                    "Şifre yalnızca uygulama içindeki erişimi korur. Dosyalar şifrelenmez ama zaten " +
                    "uygulamaya özel klasörde durur; Telegram ve Drive'a gönderilenler bu korumanın dışındadır."
            ) {
                if (!passwordSet) {
                    Hint("Kayıtlar sekmesini açmak için bir şifre belirle (en az 4 karakter).")
                }
                PasswordField(
                    label = if (passwordSet) "Şifre" else "Yeni şifre",
                    value = password,
                    onValueChange = {
                        password = it
                        error = null
                    },
                    enabled = !busy && lockedMs == 0L
                )
                if (!passwordSet) {
                    PasswordField(
                        label = "Şifre (tekrar)",
                        value = confirm,
                        onValueChange = {
                            confirm = it
                            error = null
                        },
                        enabled = !busy
                    )
                }
                error?.let { Hint(it, color = MaterialTheme.colorScheme.error) }
                if (lockedMs > 0L) {
                    Hint(
                        "Biraz bekle: ${(lockedMs + 999) / 1000} sn sonra tekrar deneyebilirsin.",
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Button(
                    onClick = { submit() },
                    enabled = !busy && lockedMs == 0L && password.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (passwordSet) "Aç" else "Şifreyi kaydet ve aç") }
                if (passwordSet) {
                    TextButton(
                        onClick = { showReset = true },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Şifremi unuttum") }
                }
            }
        }
    }

    if (showReset) {
        AlertDialog(
            onDismissRequest = { showReset = false },
            title = { Text("Şifre sıfırlansın mı?") },
            text = {
                Text(
                    "Şifre kaldırılır ve tüm kayıtlar kalıcı olarak silinir. " +
                        "Sonra yeni bir şifre belirlersin."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    RecordStore.list(context).forEach { it.delete() }
                    lock.clear()
                    passwordSet = false
                    password = ""
                    confirm = ""
                    error = null
                    lockedMs = 0L
                    showReset = false
                }) { Text("Sıfırla ve sil", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showReset = false }) { Text("Vazgeç") } }
        )
    }
}

/** Ayarlar'dan şifre belirleme / değiştirme penceresi. */
@Composable
private fun ChangePasswordDialog(lock: PinLock, onDismiss: () -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val hasPassword = remember { lock.isSet() }
    var current by remember { mutableStateOf("") }
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (hasPassword) "Kayıt şifresini değiştir" else "Kayıt şifresi belirle") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasPassword) {
                    PasswordField("Mevcut şifre", current, { current = it; error = null }, enabled = !busy)
                }
                PasswordField("Yeni şifre", first, { first = it; error = null }, enabled = !busy)
                PasswordField("Yeni şifre (tekrar)", second, { second = it; error = null }, enabled = !busy)
                error?.let { Hint(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    if (first.length < 4) {
                        error = "Yeni şifre en az 4 karakter olmalı."
                    } else if (first != second) {
                        error = "Yeni şifreler aynı değil."
                    } else {
                        busy = true
                        scope.launch {
                            val ok = !hasPassword || withContext(Dispatchers.Default) { lock.verify(current) }
                            if (ok) {
                                withContext(Dispatchers.Default) { lock.set(first) }
                                busy = false
                                onDone()
                            } else {
                                busy = false
                                error = if (lock.remainingLockMs() > 0L) {
                                    "Çok fazla hatalı deneme, biraz bekle."
                                } else {
                                    "Mevcut şifre yanlış."
                                }
                            }
                        }
                    }
                }
            ) { Text("Kaydet") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Vazgeç") } }
    )
}

@Composable
private fun RecordsContent(state: TrapState.Snapshot) {
    val context = LocalContext.current
    var refresh by remember { mutableStateOf(0) }
    val files = remember(state.captureCount, refresh) { RecordStore.list(context) }
    var pendingDelete by remember { mutableStateOf<List<File>?>(null) }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = ScreenPadding, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(CardSpacing)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${files.size} kayıt • ${RecordStore.formatSize(files.sumOf { it.length() })}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            InfoButton(
                title = "Kayıtlar",
                text = "Kayıtlar uygulamanın özel klasöründe tutulur: galeride ve diğer uygulamalarda görünmez. " +
                    "\"Aç\" ile görüntüle, \"Paylaş\" ile başka bir uygulamaya gönder (ör. galeriye kaydet). " +
                    "Uygulamayı kaldırırsan bu kayıtlar da silinir."
            )
            if (files.isNotEmpty()) {
                TextButton(onClick = { pendingDelete = files }) { Text("Tümünü sil") }
            }
        }

        if (files.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = "Henüz kayıt yok.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(files, key = { it.absolutePath }) { file ->
                    RecordRow(
                        file = file,
                        onOpen = { openRecord(context, file) },
                        onShare = { shareRecord(context, file) },
                        onDelete = { pendingDelete = listOf(file) }
                    )
                }
                item { Spacer(Modifier.height(8.dp)) }
            }
        }
    }

    pendingDelete?.let { list ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(if (list.size == 1) "Kayıt silinsin mi?" else "${list.size} kayıt silinsin mi?") },
            text = { Text("Silinen kayıtlar geri getirilemez.") },
            confirmButton = {
                TextButton(onClick = {
                    list.forEach { it.delete() }
                    pendingDelete = null
                    refresh++
                }) { Text("Sil") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Vazgeç") } }
        )
    }
}

@Composable
private fun RecordRow(file: File, onOpen: () -> Unit, onShare: () -> Unit, onDelete: () -> Unit) {
    val video = RecordStore.isVideo(file)
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Thumb(file)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault()).format(Date(file.lastModified())),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold
                )
                Hint("${if (video) "Video" else "Fotoğraf"} • ${RecordStore.formatSize(file.length())}")
                Row {
                    val padding = PaddingValues(horizontal = 8.dp)
                    TextButton(onClick = onOpen, contentPadding = padding) { Text("Aç") }
                    TextButton(onClick = onShare, contentPadding = padding) { Text("Paylaş") }
                    TextButton(
                        onClick = onDelete,
                        contentPadding = padding,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) { Text("Sil") }
                }
            }
        }
    }
}

@Composable
private fun Thumb(file: File) {
    val bitmap by produceState<ImageBitmap?>(initialValue = null, file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val size = android.util.Size(240, 240)
                val bmp = if (RecordStore.isVideo(file)) {
                    ThumbnailUtils.createVideoThumbnail(file, size, null)
                } else {
                    ThumbnailUtils.createImageThumbnail(file, size, null)
                }
                bmp.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(
        modifier = Modifier
            .size(84.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black),
        contentAlignment = Alignment.Center
    ) {
        val image = bitmap
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Text(
                text = if (RecordStore.isVideo(file)) "▶" else "…",
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun openRecord(context: Context, file: File) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(RecordStore.uriFor(context, file), RecordStore.mimeOf(file))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(intent)
    } catch (e: Exception) {
        Toast.makeText(context, "Dosyayı açacak uygulama bulunamadı.", Toast.LENGTH_SHORT).show()
    }
}

private fun shareRecord(context: Context, file: File) {
    val send = Intent(Intent.ACTION_SEND)
        .setType(RecordStore.mimeOf(file))
        .putExtra(Intent.EXTRA_STREAM, RecordStore.uriFor(context, file))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(Intent.createChooser(send, "Paylaş"))
    } catch (e: Exception) {
        Toast.makeText(context, "Paylaşılamadı.", Toast.LENGTH_SHORT).show()
    }
}
