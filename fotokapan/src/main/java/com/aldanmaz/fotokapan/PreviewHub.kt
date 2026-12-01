package com.aldanmaz.fotokapan

import android.os.Handler
import android.os.Looper
import androidx.camera.core.Preview
import android.view.Surface

/**
 * Kamera servisi ile ekran arasındaki önizleme köprüsü.
 *
 * Kamerayı servis açar ve [Preview] kullanım durumunu [register] ile buraya bildirir.
 * Ekran görünürken [attach] ile bir yüzey sağlayıcı verir, gizlenince `null` verir.
 * Böylece kamera, ekran kapalıyken de çalışmaya devam eder ve önizleme yalnızca gerektiğinde akar.
 * Tüm çağrılar ana iş parçacığına yönlendirilir (CameraX bunu şart koşar).
 */
object PreviewHub {
    private val main = Handler(Looper.getMainLooper())

    private var preview: Preview? = null
    private var provider: Preview.SurfaceProvider? = null
    private var rotation: Int = Surface.ROTATION_0

    private var appliedPreview: Preview? = null
    private var appliedProvider: Preview.SurfaceProvider? = null

    /** Servis tarafından çağrılır; `null` önizlemenin kaldırıldığı anlamına gelir. */
    fun register(newPreview: Preview?) {
        main.post {
            preview = newPreview
            apply()
        }
    }

    /** Ekran tarafından çağrılır. [surfaceProvider] `null` ise önizleme akışı durur. */
    fun attach(surfaceProvider: Preview.SurfaceProvider?, displayRotation: Int) {
        main.post {
            provider = surfaceProvider
            rotation = displayRotation
            apply()
        }
    }

    private fun apply() {
        val current = preview ?: return
        current.targetRotation = rotation
        if (current !== appliedPreview || provider !== appliedProvider) {
            current.setSurfaceProvider(provider)
            appliedPreview = current
            appliedProvider = provider
        }
    }
}
