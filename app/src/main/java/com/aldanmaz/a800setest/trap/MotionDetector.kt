package com.aldanmaz.a800setest.trap

import androidx.camera.core.ImageProxy
import kotlin.math.abs

/**
 * Kare farkı ile hareket algılama.
 *
 * Görüntünün parlaklık (Y) düzlemi küçük bir ızgaraya (80x60) indirgenir ve bir önceki
 * kareyle karşılaştırılır. Parlaklığı [pixelThreshold]'dan fazla değişen hücrelerin oranı
 * [areaRatio]'yu aşarsa hareket var sayılır.
 */
class MotionDetector(
    private val pixelThreshold: Int,
    private val areaRatio: Double
) {
    private val previous = IntArray(GRID_W * GRID_H)
    private var hasPrevious = false

    /** Bir sonraki karenin referans alınmasını sağlar (ör. fotoğraf çekildikten sonra). */
    fun reset() {
        hasPrevious = false
    }

    /** @return bu kare önceki kareye göre hareket içeriyorsa true */
    fun process(image: ImageProxy): Boolean {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val width = image.width
        val height = image.height

        var changed = 0
        for (gy in 0 until GRID_H) {
            val y = gy * height / GRID_H
            for (gx in 0 until GRID_W) {
                val x = gx * width / GRID_W
                val index = y * rowStride + x * pixelStride
                val value = buffer.get(index).toInt() and 0xFF
                val i = gy * GRID_W + gx
                if (hasPrevious && abs(value - previous[i]) > pixelThreshold) changed++
                previous[i] = value
            }
        }

        val first = !hasPrevious
        hasPrevious = true
        if (first) return false
        return changed.toDouble() / (GRID_W * GRID_H) >= areaRatio
    }

    companion object {
        private const val GRID_W = 80
        private const val GRID_H = 60

        /** Hassasiyet 1..10 -> değişen alan oranı (%10 .. %1). */
        fun areaRatioFor(sensitivity: Int): Double = 0.11 - 0.01 * sensitivity.coerceIn(1, 10)

        const val DEFAULT_PIXEL_THRESHOLD = 25
    }
}
