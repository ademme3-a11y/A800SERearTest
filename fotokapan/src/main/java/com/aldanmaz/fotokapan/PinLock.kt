package com.aldanmaz.fotokapan

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Kayıtlar sekmesinin şifresi. Şifre düz metin saklanmaz: rastgele tuzla PBKDF2-HMAC-SHA256
 * özeti tutulur. Art arda 5 yanlış denemeden sonra giderek uzayan bekleme uygulanır.
 *
 * Bu kilit yalnızca uygulama içindeki erişimi korur; kayıt dosyaları şifrelenmez, ancak zaten
 * uygulamaya özel klasördedir ([RecordStore]). Hesaplama ağırdır, ana iş parçacığında çağırma.
 */
class PinLock(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isSet(): Boolean = prefs.contains(KEY_HASH) && prefs.contains(KEY_SALT)

    fun set(password: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs.edit()
            .putString(KEY_SALT, encode(salt))
            .putString(KEY_HASH, encode(hash(password, salt)))
            .putInt(KEY_FAILED, 0)
            .putLong(KEY_LOCK_UNTIL, 0L)
            .apply()
    }

    /** Beklemedeyse ya da şifre yanlışsa false. Yanlış denemeleri sayar. */
    fun verify(password: String): Boolean {
        if (remainingLockMs() > 0) return false
        val salt = decode(prefs.getString(KEY_SALT, null) ?: return false)
        val expected = decode(prefs.getString(KEY_HASH, null) ?: return false)
        val ok = MessageDigest.isEqual(expected, hash(password, salt))
        if (ok) {
            prefs.edit().putInt(KEY_FAILED, 0).putLong(KEY_LOCK_UNTIL, 0L).apply()
        } else {
            val failed = prefs.getInt(KEY_FAILED, 0) + 1
            val lockMs = if (failed >= 5) minOf(30_000L * (failed - 4), 300_000L) else 0L
            prefs.edit()
                .putInt(KEY_FAILED, failed)
                .putLong(KEY_LOCK_UNTIL, if (lockMs > 0) System.currentTimeMillis() + lockMs else 0L)
                .apply()
        }
        return ok
    }

    /** Şifreyi kaldırır (şifresi unutulup sıfırlanırken kayıtlarla birlikte). */
    fun clear() {
        prefs.edit().clear().apply()
    }

    fun remainingLockMs(): Long =
        (prefs.getLong(KEY_LOCK_UNTIL, 0L) - System.currentTimeMillis()).coerceAtLeast(0L)

    private fun hash(password: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256))
            .encoded

    private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun decode(text: String): ByteArray = Base64.decode(text, Base64.NO_WRAP)

    private companion object {
        const val PREFS = "fotokapan_lock"
        const val KEY_SALT = "salt"
        const val KEY_HASH = "hash"
        const val KEY_FAILED = "failed"
        const val KEY_LOCK_UNTIL = "lock_until"
        const val ITERATIONS = 120_000
    }
}
