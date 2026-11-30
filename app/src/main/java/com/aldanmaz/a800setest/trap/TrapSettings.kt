package com.aldanmaz.a800setest.trap

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Kalıcı ayarlar (SharedPreferences). Servis başlarken okunur. */
class TrapSettings(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 1 (az hassas) .. 10 (çok hassas) */
    var sensitivity: Int
        get() = prefs.getInt(KEY_SENSITIVITY, 5).coerceIn(1, 10)
        set(value) = prefs.edit().putInt(KEY_SENSITIVITY, value.coerceIn(1, 10)).apply()

    /** İki fotoğraf arasındaki minimum bekleme (saniye). */
    var cooldownSeconds: Int
        get() = prefs.getInt(KEY_COOLDOWN, 10).coerceIn(2, 120)
        set(value) = prefs.edit().putInt(KEY_COOLDOWN, value.coerceIn(2, 120)).apply()

    var useFrontCamera: Boolean
        get() = prefs.getBoolean(KEY_FRONT, false)
        set(value) = prefs.edit().putBoolean(KEY_FRONT, value).apply()

    private companion object {
        const val PREFS = "fotokapan_settings"
        const val KEY_SENSITIVITY = "sensitivity"
        const val KEY_COOLDOWN = "cooldown_seconds"
        const val KEY_FRONT = "use_front_camera"
    }
}

/** Servis ile arayüz arasında paylaşılan anlık durum. */
object TrapState {
    data class Snapshot(
        val running: Boolean = false,
        val photoCount: Int = 0,
        val lastEvent: String = "Henüz başlatılmadı."
    )

    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state

    fun update(transform: (Snapshot) -> Snapshot) {
        _state.value = transform(_state.value)
    }
}
