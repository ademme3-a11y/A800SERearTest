package com.aldanmaz.fotokapan

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

enum class FlashOption(val label: String) {
    OFF("Kapalı"),
    AUTO("Oto"),
    ON("Açık"),
    TORCH("Sürekli")
}

enum class CaptureOption(val label: String) {
    PHOTO("Fotoğraf"),
    VIDEO("10 sn video")
}

/** Kalıcı ayarlar (SharedPreferences). Servis başlarken okunur. */
class TrapSettings(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 1 (az hassas) .. 10 (çok hassas) */
    var sensitivity: Int
        get() = prefs.getInt(KEY_SENSITIVITY, 5).coerceIn(1, 10)
        set(value) = prefs.edit().putInt(KEY_SENSITIVITY, value.coerceIn(1, 10)).apply()

    /** İki kayıt arasındaki minimum bekleme (saniye). */
    var cooldownSeconds: Int
        get() = prefs.getInt(KEY_COOLDOWN, 10).coerceIn(2, 120)
        set(value) = prefs.edit().putInt(KEY_COOLDOWN, value.coerceIn(2, 120)).apply()

    var useFrontCamera: Boolean
        get() = prefs.getBoolean(KEY_FRONT, false)
        set(value) = prefs.edit().putBoolean(KEY_FRONT, value).apply()

    var flash: FlashOption
        get() = runCatching { FlashOption.valueOf(prefs.getString(KEY_FLASH, null) ?: "") }
            .getOrDefault(FlashOption.OFF)
        set(value) = prefs.edit().putString(KEY_FLASH, value.name).apply()

    var captureMode: CaptureOption
        get() = runCatching { CaptureOption.valueOf(prefs.getString(KEY_CAPTURE, null) ?: "") }
            .getOrDefault(CaptureOption.PHOTO)
        set(value) = prefs.edit().putString(KEY_CAPTURE, value.name).apply()

    /** Elle pozlama telafisi (EV). Görüntü çok parlaksa eksiye, karanlıksa artıya çekilir. */
    var exposureEv: Float
        get() = prefs.getFloat(KEY_EXPOSURE, 0f).coerceIn(-3f, 3f)
        set(value) = prefs.edit().putFloat(KEY_EXPOSURE, value.coerceIn(-3f, 3f)).apply()

    /** Videoyu sesli kaydet (mikrofon izni gerekir). */
    var videoAudio: Boolean
        get() = prefs.getBoolean(KEY_AUDIO, false)
        set(value) = prefs.edit().putBoolean(KEY_AUDIO, value).apply()

    var nightMode: Boolean
        get() = prefs.getBoolean(KEY_NIGHT, false)
        set(value) = prefs.edit().putBoolean(KEY_NIGHT, value).apply()

    var driveUpload: Boolean
        get() = prefs.getBoolean(KEY_DRIVE_UPLOAD, false)
        set(value) = prefs.edit().putBoolean(KEY_DRIVE_UPLOAD, value).apply()

    /** Kullanıcı Drive iznini en az bir kez onayladı mı. */
    var driveConnected: Boolean
        get() = prefs.getBoolean(KEY_DRIVE_CONNECTED, false)
        set(value) = prefs.edit().putBoolean(KEY_DRIVE_CONNECTED, value).apply()

    var driveFolderId: String
        get() = prefs.getString(KEY_DRIVE_FOLDER, "") ?: ""
        set(value) = prefs.edit().putString(KEY_DRIVE_FOLDER, value).apply()

    /** Nöbet ekranında kamera önizlemesini göster. */
    var showPreview: Boolean
        get() = prefs.getBoolean(KEY_PREVIEW, true)
        set(value) = prefs.edit().putBoolean(KEY_PREVIEW, value).apply()

    /** Hareket olunca telefonda (sessiz) bildirim göster. */
    var notifyOnMotion: Boolean
        get() = prefs.getBoolean(KEY_NOTIFY, true)
        set(value) = prefs.edit().putBoolean(KEY_NOTIFY, value).apply()

    /** BotFather'dan alınan bot token'ı. */
    var telegramToken: String
        get() = prefs.getString(KEY_TG_TOKEN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_TG_TOKEN, value).apply()

    /** Mesajların gönderileceği ve komutların kabul edileceği tek sohbet. 0 = ayarlanmadı. */
    var telegramChatId: Long
        get() = prefs.getLong(KEY_TG_CHAT, 0L)
        set(value) = prefs.edit().putLong(KEY_TG_CHAT, value).apply()

    /** Hareket kayıtlarını Telegram'a gönder. */
    var telegramSend: Boolean
        get() = prefs.getBoolean(KEY_TG_SEND, false)
        set(value) = prefs.edit().putBoolean(KEY_TG_SEND, value).apply()

    /** Telegram'dan komut kabul et (/foto, /canli ...). */
    var telegramCommands: Boolean
        get() = prefs.getBoolean(KEY_TG_COMMANDS, false)
        set(value) = prefs.edit().putBoolean(KEY_TG_COMMANDS, value).apply()

    private companion object {
        const val PREFS = "fotokapan_settings"
        const val KEY_SENSITIVITY = "sensitivity"
        const val KEY_COOLDOWN = "cooldown_seconds"
        const val KEY_FRONT = "use_front_camera"
        const val KEY_FLASH = "flash"
        const val KEY_CAPTURE = "capture_mode"
        const val KEY_NIGHT = "night_mode"
        const val KEY_AUDIO = "video_audio"
        const val KEY_EXPOSURE = "exposure_ev"
        const val KEY_DRIVE_UPLOAD = "drive_upload"
        const val KEY_DRIVE_CONNECTED = "drive_connected"
        const val KEY_DRIVE_FOLDER = "drive_folder_id"
        const val KEY_PREVIEW = "show_preview"
        const val KEY_NOTIFY = "notify_on_motion"
        const val KEY_TG_TOKEN = "telegram_token"
        const val KEY_TG_CHAT = "telegram_chat_id"
        const val KEY_TG_SEND = "telegram_send"
        const val KEY_TG_COMMANDS = "telegram_commands"
    }
}

/** Servis ile arayüz arasında paylaşılan anlık durum. */
object TrapState {
    data class Snapshot(
        val running: Boolean = false,
        val captureCount: Int = 0,
        val lastEvent: String = "Henüz başlatılmadı.",
        val driveStatus: String = "",
        val telegramStatus: String = "",
        val cameraNote: String = "",
        val previewAvailable: Boolean = true
    )

    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state

    fun update(transform: (Snapshot) -> Snapshot) {
        _state.update(transform)
    }
}
